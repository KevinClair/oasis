package com.github.kevin.oasis.services.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.DispatchQueueDao;
import com.github.kevin.oasis.dao.JobFireLogDao;
import com.github.kevin.oasis.dao.JobInfoDao;
import com.github.kevin.oasis.models.entity.DispatchQueue;
import com.github.kevin.oasis.models.entity.JobFireLog;
import com.github.kevin.oasis.models.entity.JobInfo;
import com.github.kevin.oasis.models.vo.schedule.DispatchRetryPayload;
import com.github.kevin.oasis.services.DispatchResult;
import com.github.kevin.oasis.services.ExecutorDispatchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * dispatch_queue 异步重试处理器。
 * 负责失败下发的异步重试与最终失败补偿。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DispatchRetryService {

    private final SchedulerRuntimeProperties runtimeProperties;
    private final DispatchQueueDao dispatchQueueDao;
    private final JobInfoDao jobInfoDao;
    private final JobFireLogDao jobFireLogDao;
    private final ExecutorDispatchService executorDispatchService;

    @Qualifier("retryExecutor")
    private final ThreadPoolExecutor retryExecutor;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 每个应用的并发限流信号量，key 为 appCode。
     */
    private final ConcurrentHashMap<String, Semaphore> appPermits = new ConcurrentHashMap<>();

    @Scheduled(fixedDelayString = "${oasis.scheduler.runtime.dispatch-retry-interval-ms:1000}")
    public void retryDispatchQueue() {
        if (!runtimeProperties.isEnabled() || !runtimeProperties.isDispatchRetryEnabled()) {
            return;
        }

        long now = System.currentTimeMillis();
        // 节点异常退出后，PROCESSING 记录会悬挂；这里做超时恢复，避免任务永久卡死。
        long stuckBefore = now - runtimeProperties.getDispatchRetryMaxBackoffMs();
        dispatchQueueDao.recoverStuckProcessing(stuckBefore, now);

        List<DispatchQueue> dueRecords = dispatchQueueDao.selectDueRecords(now, runtimeProperties.getDispatchRetryBatchSize());
        if (dueRecords == null || dueRecords.isEmpty()) {
            return;
        }

        // 批量加载 JobInfo，避免 N+1 查询
        Map<Long, JobInfo> jobInfoMap = batchLoadJobInfoFromQueues(dueRecords);
        // 并发消费：队列记录已通过 claimProcessing 做 CAS 抢占，不会重复下发。
        // PROCESSING 悬挂由 recoverStuckProcessing 兜底，不会因并发而丢任务。
        for (DispatchQueue queue : dueRecords) {
            JobInfo jobInfo = jobInfoMap.get(queue.getJobId());
            retryExecutor.execute(() -> processSingleRecord(queue, now, jobInfo));
        }
    }

    private Map<Long, JobInfo> batchLoadJobInfoFromQueues(List<DispatchQueue> queues) {
        List<Long> jobIds = queues.stream()
                .map(DispatchQueue::getJobId)
                .distinct()
                .collect(Collectors.toList());
        List<JobInfo> jobInfos = jobInfoDao.selectByIds(jobIds);
        return jobInfos.stream()
                .collect(Collectors.toMap(JobInfo::getId, Function.identity()));
    }

    private void processSingleRecord(DispatchQueue queue, long now, JobInfo jobInfo) {
        try {
            // 先抢占队列记录，避免多线程/多节点重复消费。
            if (dispatchQueueDao.claimProcessing(queue.getId()) <= 0) {
                return;
            }

            DispatchRetryPayload payload;
            try {
                payload = parsePayload(queue.getPayload());
            } catch (Exception e) {
                // 载荷损坏永远无法重试成功：直接判死，避免 PROCESSING→超时恢复→再失败 的无限循环。
                log.error("dispatch retry payload corrupted, mark dead, queueId={}", queue.getId(), e);
                markDeadWithCompensation(queue, DispatchRetryPayload.builder().maxRetry(0).build(),
                        "重试载荷损坏: " + e.getMessage());
                jobFireLogDao.updateDispatch(JobFireLog.builder()
                        .id(queue.getFireLogId())
                        .status("FAILED")
                        .attemptNo(queue.getRetryCount() + 1)
                        .errorMessage("重试载荷损坏")
                        .finishTime(System.currentTimeMillis())
                        .build());
                return;
            }
            if (jobInfo == null) {
                markDeadWithCompensation(queue, payload, "任务不存在");
                jobFireLogDao.updateDispatch(JobFireLog.builder()
                        .id(queue.getFireLogId())
                        .status("FAILED")
                        .attemptNo(queue.getRetryCount() + 1)
                        .errorMessage("任务不存在")
                        .finishTime(System.currentTimeMillis())
                        .build());
                return;
            }

            // 下发前检查执行日志终态：上次下发可能超时但执行器实际已接受并回调成功，
            // 此时跳过重试避免任务被重复执行；被 COVER_EARLY 取消的日志同样不再重试。
            JobFireLog fireLog = jobFireLogDao.selectById(queue.getFireLogId());
            if (fireLog != null && "SUCCESS".equals(fireLog.getStatus())) {
                log.info("fire log already SUCCESS, skip retry, queueId={}, fireLogId={}",
                        queue.getId(), queue.getFireLogId());
                dispatchQueueDao.markSuccess(queue.getId());
                return;
            }
            if (fireLog != null && "CANCELLED".equals(fireLog.getStatus())) {
                log.info("fire log cancelled, stop retry, queueId={}, fireLogId={}",
                        queue.getId(), queue.getFireLogId());
                markDeadWithCompensation(queue, payload, "执行日志已取消");
                return;
            }

            String appCode = jobInfo.getAppCode() == null ? "" : jobInfo.getAppCode();
            Semaphore appPermit = appPermits.computeIfAbsent(appCode,
                    code -> new Semaphore(Math.max(1, runtimeProperties.getRetryMaxConcurrentPerApp()), true));
            try {
                appPermit.acquire();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                // 优雅停机：释放抢占并按基础退避重新入队，避免记录悬挂到超时恢复。
                dispatchQueueDao.reschedule(queue.getId(), queue.getRetryCount(),
                        now + runtimeProperties.getDispatchRetryBackoffMs(), queue.getPayload());
                return;
            }
            int attemptNo;
            DispatchResult result;
            try {
                attemptNo = queue.getRetryCount() + 2;
                result = executorDispatchService.dispatch(jobInfo, queue.getFireLogId(), attemptNo, payload.getTriggerParam());
            } finally {
                appPermit.release();
            }

            if (result.isSuccess()) {
                onRetrySuccess(queue, attemptNo, result);
                return;
            }

            onRetryFail(queue, payload, now, attemptNo, result.getErrorMessage());
        } catch (Exception e) {
            log.error("dispatch retry process failed, queueId={}", queue.getId(), e);
        }
    }

    private void onRetrySuccess(DispatchQueue queue, int attemptNo, DispatchResult result) {
        dispatchQueueDao.markSuccess(queue.getId());
        jobFireLogDao.updateDispatch(JobFireLog.builder()
                .id(queue.getFireLogId())
                .status("RUNNING")
                .attemptNo(attemptNo)
                .executorAddress(result.getExecutorAddress())
                .errorMessage(result.getErrorMessage())
                .finishTime(null)
                .build());
    }

    private void onRetryFail(DispatchQueue queue, DispatchRetryPayload payload, long now, int attemptNo, String errorMessage) throws Exception {
        int maxRetry = payload.getMaxRetry() == null ? 0 : payload.getMaxRetry();
        int nextRetryCount = queue.getRetryCount() + 1;

        if (nextRetryCount >= maxRetry) {
            markDeadWithCompensation(queue, payload, errorMessage);
            jobFireLogDao.updateDispatch(JobFireLog.builder()
                    .id(queue.getFireLogId())
                    .status("FAILED")
                    .attemptNo(attemptNo)
                    .errorMessage(errorMessage)
                    .finishTime(System.currentTimeMillis())
                    .build());
            return;
        }

        payload.setLastError(errorMessage);
        long nextRetryTime = now + calculateBackoff(nextRetryCount);
        dispatchQueueDao.reschedule(queue.getId(), nextRetryCount, nextRetryTime, objectMapper.writeValueAsString(payload));

        // 重试窗口内保持 PENDING，表示还有后续补偿机会。
        jobFireLogDao.updateDispatch(JobFireLog.builder()
                .id(queue.getFireLogId())
                .status("PENDING")
                .attemptNo(attemptNo)
                .errorMessage(errorMessage)
                .finishTime(null)
                .build());
    }

    private void markDeadWithCompensation(DispatchQueue queue, DispatchRetryPayload payload, String errorMessage) throws Exception {
        payload.setLastError(errorMessage);
        dispatchQueueDao.markDead(queue.getId(), objectMapper.writeValueAsString(payload));
    }

    private DispatchRetryPayload parsePayload(String payload) throws Exception {
        if (payload == null || payload.isBlank()) {
            return DispatchRetryPayload.builder().triggerParam(null).maxRetry(0).build();
        }
        return objectMapper.readValue(payload, DispatchRetryPayload.class);
    }

    private long calculateBackoff(int retryCount) {
        long base = runtimeProperties.getDispatchRetryBackoffMs();
        long max = runtimeProperties.getDispatchRetryMaxBackoffMs();
        long factor = 1L << Math.min(10, Math.max(0, retryCount - 1));
        long backoff = base * factor;
        return Math.min(backoff, max);
    }
}
