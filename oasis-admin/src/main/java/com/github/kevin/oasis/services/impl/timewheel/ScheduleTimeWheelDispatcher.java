package com.github.kevin.oasis.services.impl.timewheel;

import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.JobInfoDao;
import com.github.kevin.oasis.dao.JobScheduleDao;
import com.github.kevin.oasis.global.metrics.SchedulerMetrics;
import com.github.kevin.oasis.models.entity.JobInfo;
import com.github.kevin.oasis.models.entity.JobSchedule;
import com.github.kevin.oasis.services.JobTriggerExecutorService;
import com.github.kevin.oasis.services.impl.ShardLeaseCoordinator;
import com.github.kevin.oasis.services.impl.TriggerPlanComputer;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * 独立时间轮调度组件：
 * 1) 预加载未来窗口任务到时间轮
 * 2) tick 线程仅消费当前槽到期任务
 * 3) 触发阶段仍用 CAS 抢占，保证集群幂等
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ScheduleTimeWheelDispatcher {

    private final SchedulerRuntimeProperties runtimeProperties;
    private final JobScheduleDao jobScheduleDao;
    private final JobInfoDao jobInfoDao;
    private final JobTriggerExecutorService jobTriggerExecutorService;
    private final ShardLeaseCoordinator shardLeaseCoordinator;
    private final TriggerPlanComputer triggerPlanComputer;
    private final SchedulerMetrics schedulerMetrics;

    private ScheduleTimeWheel timeWheel;

    /**
     * 上一次 tick 的时间戳，用于计算 tick 滞后（oasis_timewheel_tick_lag）。
     */
    private long lastTickAt;

    /**
     * 预加载轮次计数，用于低频执行去重表清理。
     */
    private int preloadRounds;

    @PostConstruct
    public void init() {
        timeWheel = new ScheduleTimeWheel(
                runtimeProperties.getTimeWheelTickMs(),
                runtimeProperties.getTimeWheelSlotCount()
        );
    }

    @Scheduled(fixedDelayString = "${oasis.scheduler.runtime.time-wheel-preload-interval-ms:1000}")
    public void preloadWindowTasks() {
        if (!runtimeProperties.isEnabled() || !runtimeProperties.isTimeWheelEnabled()) {
            return;
        }

        long now = System.currentTimeMillis();
        long end = now + runtimeProperties.getTimeWheelPreloadWindowMs();
        List<JobSchedule> schedules = selectWindowSchedules(end);

        // 每 30 轮清理一次未触发且已过期的去重条目，防止任务被删除/跳过后 key 永久残留。
        if (++preloadRounds % 30 == 0) {
            timeWheel.cleanExpiredDedup(now - runtimeProperties.getTimeWheelPreloadWindowMs());
        }

        if (schedules == null || schedules.isEmpty()) {
            return;
        }

        for (JobSchedule schedule : schedules) {
            timeWheel.addTask(ScheduleWheelTask.builder()
                    .jobId(schedule.getJobId())
                    .expectedVersion(schedule.getVersion())
                    .expectedNextTriggerTime(schedule.getNextTriggerTime())
                    .build(), now);
        }
    }

    @Scheduled(fixedDelayString = "${oasis.scheduler.runtime.time-wheel-tick-ms:1000}")
    public void consumeTick() {
        if (!runtimeProperties.isEnabled() || !runtimeProperties.isTimeWheelEnabled()) {
            return;
        }

        long now = System.currentTimeMillis();
        // fixedDelay 语义下实际间隔 = tickMs + 上轮耗时；超出配置间隔的部分即 tick 滞后。
        if (lastTickAt > 0) {
            schedulerMetrics.setTimewheelTickLagMs(now - lastTickAt - runtimeProperties.getTimeWheelTickMs());
        }
        lastTickAt = now;
        List<ScheduleWheelTask> dueTasks = timeWheel.pollDueTasks(now);
        if (dueTasks.isEmpty()) {
            return;
        }

        for (ScheduleWheelTask task : dueTasks) {
            processDueTask(task, now);
        }
    }

    private List<JobSchedule> selectWindowSchedules(long end) {
        int limit = runtimeProperties.getTimeWheelPreloadBatchSize();
        if (runtimeProperties.isShardLeaseEnabled()) {
            List<Integer> ownedShardIds = shardLeaseCoordinator.getOwnedShardIds();
            if (ownedShardIds == null || ownedShardIds.isEmpty()) {
                return Collections.emptyList();
            }
            return jobScheduleDao.selectSchedulesDueBeforeByShards(end, limit, ownedShardIds);
        }
        return jobScheduleDao.selectSchedulesDueBefore(end, limit);
    }

    private void processDueTask(ScheduleWheelTask task, long now) {
        try {
            JobInfo jobInfo = jobInfoDao.selectById(task.getJobId());
            TriggerPlanComputer.TriggerPlan plan = triggerPlanComputer.compute(jobInfo, now);

            int claimed = jobScheduleDao.claimAndUpdateNextTrigger(
                    task.getJobId(),
                    task.getExpectedVersion(),
                    task.getExpectedNextTriggerTime(),
                    plan.nextTriggerTime(),
                    plan.triggerStatus()
            );

            if (claimed <= 0 || !plan.fireNow()) {
                return;
            }

            // 抢占成功后再处理错失触发，避免多节点重复执行。
            JobSchedule schedule = jobScheduleDao.selectByJobId(task.getJobId());
            if (schedule != null && triggerPlanComputer.isMisfireIgnored(schedule.getMisfireStrategy(), task.getExpectedNextTriggerTime(), now)) {
                log.info("timewheel misfire skip, jobId={}, triggerTime={}, strategy={}",
                        task.getJobId(), task.getExpectedNextTriggerTime(), schedule.getMisfireStrategy());
                return;
            }

            jobTriggerExecutorService.triggerAsync(jobInfo, "SCHEDULE", null, 1);
        } catch (Exception e) {
            log.error("time wheel process task failed, jobId={}", task.getJobId(), e);
        }
    }

    /**
     * 从时间轮移除指定 job 的去重条目。
     * job 被禁用/删除或调度配置变更时调用，避免旧任务残留并错误触发。
     */
    public void removeJobFromWheel(Long jobId) {
        if (jobId != null && timeWheel != null) {
            timeWheel.removeDedupByJobId(jobId);
        }
    }
}

