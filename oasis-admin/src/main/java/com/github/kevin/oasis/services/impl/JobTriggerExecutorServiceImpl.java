package com.github.kevin.oasis.services.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.DispatchQueueDao;
import com.github.kevin.oasis.dao.JobFireLogDao;
import com.github.kevin.oasis.global.metrics.SchedulerMetrics;
import com.github.kevin.oasis.models.entity.DispatchQueue;
import com.github.kevin.oasis.models.entity.JobFireLog;
import com.github.kevin.oasis.models.entity.JobInfo;
import com.github.kevin.oasis.models.vo.schedule.DispatchRetryPayload;
import com.github.kevin.oasis.services.DispatchResult;
import com.github.kevin.oasis.services.ExecutorDispatchService;
import com.github.kevin.oasis.services.JobTriggerExecutorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 调度触发执行服务。
 * 集成阻塞策略：COVER_EARLY / DISCARD_LATER / SERIAL_EXECUTION。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class JobTriggerExecutorServiceImpl implements JobTriggerExecutorService {

    private static final String BLOCK_DISCARD = "DISCARD_LATER";
    private static final String BLOCK_COVER = "COVER_EARLY";

    private final JobFireLogDao jobFireLogDao;
    private final DispatchQueueDao dispatchQueueDao;
    private final ExecutorDispatchService executorDispatchService;
    private final SchedulerRuntimeProperties runtimeProperties;
    @Qualifier("triggerExecutor")
    private final ThreadPoolExecutor triggerExecutor;
    private final PlatformTransactionManager transactionManager;
    private final SchedulerMetrics schedulerMetrics;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private TransactionTemplate transactionTemplate;

    @PostConstruct
    public void init() {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public void triggerAsync(JobInfo jobInfo, String triggerType, String triggerParam, Integer attemptNo) {
        if (jobInfo == null || Boolean.FALSE.equals(jobInfo.getStatus())) {
            return;
        }
        triggerExecutor.execute(() -> {
            try {
                trigger(jobInfo, triggerType, triggerParam, attemptNo);
            } catch (Exception e) {
                log.error("async trigger failed, jobId={}, triggerType={}", jobInfo.getId(), triggerType, e);
            }
        });
    }

    /**
     * 触发流程拆分为三段：
     * <ul>
     *   <li>阶段 A（短事务）：阻塞策略检查 + 落 PENDING 执行日志；</li>
     *   <li>阶段 B（无事务）：执行器 HTTP 下发，可阻塞最长读超时时间，不占用数据库连接；</li>
     *   <li>阶段 C（短事务）：更新执行日志状态 + 失败时入补偿重试队列。</li>
     * </ul>
     */
    @Override
    public Long trigger(JobInfo jobInfo, String triggerType, String triggerParam, Integer attemptNo) {
        long startNanos = System.nanoTime();
        int realAttempt = attemptNo == null || attemptNo <= 0 ? 1 : attemptNo;

        // 阶段 A：短事务内完成阻塞策略检查与执行日志落库
        Long fireLogId = transactionTemplate.execute(status -> {
            if (realAttempt == 1) {
                Long blocked = applyBlockStrategy(jobInfo);
                if (blocked == null) {
                    // DISCARD_LATER：跳过本次触发
                    return null;
                }
            }

            JobFireLog log = JobFireLog.builder()
                    .jobId(jobInfo.getId())
                    .triggerTime(System.currentTimeMillis())
                    .triggerType(triggerType)
                    .status("PENDING")
                    .attemptNo(realAttempt)
                    .traceId(UUID.randomUUID().toString().replace("-", ""))
                    .build();
            jobFireLogDao.insert(log);
            return log.getId();
        });
        if (fireLogId == null) {
            return null;
        }

        try {
            // 阶段 B：网络下发，无事务
            DispatchResult dispatchResult = executorDispatchService.dispatch(jobInfo, fireLogId, realAttempt, triggerParam);

            // 阶段 C：短事务内更新状态并入队补偿
            transactionTemplate.executeWithoutResult(status -> {
                boolean enqueueRetry = shouldEnqueueRetry(jobInfo, dispatchResult);

                JobFireLog dispatchLog = JobFireLog.builder()
                        .id(fireLogId)
                        .attemptNo(realAttempt)
                        .executorAddress(dispatchResult.getExecutorAddress())
                        .status(dispatchResult.isSuccess() ? "RUNNING" : (enqueueRetry ? "PENDING" : "FAILED"))
                        .errorMessage(dispatchResult.getErrorMessage())
                        .finishTime(dispatchResult.isSuccess() || enqueueRetry ? null : System.currentTimeMillis())
                        .build();
                jobFireLogDao.updateDispatch(dispatchLog);

                if (enqueueRetry) {
                    enqueueRetryRecord(jobInfo, fireLogId, realAttempt, dispatchResult, triggerParam);
                }
            });

            schedulerMetrics.recordTrigger(dispatchResult.isSuccess(), System.nanoTime() - startNanos);
            return fireLogId;
        } catch (RuntimeException e) {
            // 下发/落库异常同样计为失败触发，保证 result=failure 速率完整
            schedulerMetrics.recordTrigger(false, System.nanoTime() - startNanos);
            throw e;
        }
    }

    /**
     * 阻塞策略处理。
     *
     * @return null 表示 DISCARD_LATER（跳过本次），非 null 表示可继续触发
     */
    private Long applyBlockStrategy(JobInfo jobInfo) {
        String blockStrategy = jobInfo.getBlockStrategy();
        if (blockStrategy == null || blockStrategy.isBlank()) {
            return jobInfo.getId(); // 无阻塞策略，直接放行
        }

        List<JobFireLog> runningLogs = jobFireLogDao.selectRunningByJobId(jobInfo.getId());
        if (runningLogs == null || runningLogs.isEmpty()) {
            return jobInfo.getId(); // 无运行中任务，放行
        }

        String strategy = blockStrategy.trim().toUpperCase();

        if (BLOCK_DISCARD.equals(strategy)) {
            log.info("block strategy DISCARD_LATER: skip trigger, jobId={}, runningLogs={}", jobInfo.getId(), runningLogs.size());
            return null;
        }

        if (BLOCK_COVER.equals(strategy)) {
            int cancelled = jobFireLogDao.cancelRunningByJobId(jobInfo.getId());
            log.info("block strategy COVER_EARLY: cancelled {} running logs, jobId={}", cancelled, jobInfo.getId());
            return jobInfo.getId();
        }

        // SERIAL_EXECUTION 及其他：默认跳过
        log.info("block strategy {}: skip trigger, jobId={}, runningLogs={}", strategy, jobInfo.getId(), runningLogs.size());
        return null;
    }

    private boolean shouldEnqueueRetry(JobInfo jobInfo, DispatchResult dispatchResult) {
        if (dispatchResult.isSuccess()) {
            return false;
        }
        if (!runtimeProperties.isDispatchRetryEnabled()) {
            return false;
        }
        return jobInfo.getRetryCount() != null && jobInfo.getRetryCount() > 0;
    }

    private void enqueueRetryRecord(JobInfo jobInfo, Long fireLogId, Integer attemptNo, DispatchResult dispatchResult, String triggerParam) {
        try {
            DispatchRetryPayload payload = DispatchRetryPayload.builder()
                    .triggerParam(triggerParam)
                    .maxRetry(jobInfo.getRetryCount())
                    .lastError(dispatchResult.getErrorMessage())
                    .build();

            dispatchQueueDao.insert(DispatchQueue.builder()
                    .fireLogId(fireLogId)
                    .jobId(jobInfo.getId())
                    // 无可用节点/连接失败时没有目标地址；列 NOT NULL，用空串占位（重试时会重新路由）
                    .targetAddress(dispatchResult.getExecutorAddress() == null ? "" : dispatchResult.getExecutorAddress())
                    .payload(objectMapper.writeValueAsString(payload))
                    .status("PENDING")
                    .retryCount(0)
                    .nextRetryTime(System.currentTimeMillis() + runtimeProperties.getDispatchRetryBackoffMs())
                    .build());
        } catch (Exception e) {
            jobFireLogDao.updateDispatch(JobFireLog.builder()
                    .id(fireLogId)
                    .status("FAILED")
                    .attemptNo(attemptNo)
                    .errorMessage("重试入队失败:" + e.getMessage())
                    .finishTime(System.currentTimeMillis())
                    .build());
        }
    }
}
