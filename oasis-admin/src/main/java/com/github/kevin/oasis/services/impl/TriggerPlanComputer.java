package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.models.entity.JobInfo;
import com.github.kevin.oasis.services.strategy.schedule.ScheduleTypeStrategyRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 触发计划计算器：ScheduleScannerService 与 ScheduleTimeWheelDispatcher 共用的唯一实现。
 * <ul>
 *   <li>任务禁用/不存在：next 置为 MAX，不再触发；</li>
 *   <li>ONCE 单次任务：立即触发一次，随后 next 置为 MAX；</li>
 *   <li>周期任务：以 now 为基准计算下一次触发时间（FIRE_ONCE 语义：misfire 后只补跑一次，
 *       下一次触发必须落在未来，绝不因历史欠账而禁用任务）；</li>
 *   <li>配置非法（无法解析或算出的时间不在未来）：禁用调度并告警日志。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class TriggerPlanComputer {

    public static final Long DISABLED_NEXT_TRIGGER_TIME = Long.MAX_VALUE;

    private final ScheduleTypeStrategyRegistry scheduleTypeStrategyRegistry;
    private final SchedulerRuntimeProperties runtimeProperties;

    public TriggerPlan compute(JobInfo jobInfo, long now) {
        if (jobInfo == null || Boolean.FALSE.equals(jobInfo.getStatus())) {
            return new TriggerPlan(DISABLED_NEXT_TRIGGER_TIME, false, false);
        }

        if (scheduleTypeStrategyRegistry.isOneShot(jobInfo.getScheduleType())) {
            return new TriggerPlan(DISABLED_NEXT_TRIGGER_TIME, false, true);
        }

        Long nextTriggerTime = scheduleTypeStrategyRegistry.nextTriggerTime(
                jobInfo.getScheduleType(),
                jobInfo.getScheduleConf(),
                now
        );
        if (nextTriggerTime == null || nextTriggerTime <= now) {
            log.warn("invalid schedule conf, disable job, jobId={}, type={}, conf={}",
                    jobInfo.getId(), jobInfo.getScheduleType(), jobInfo.getScheduleConf());
            return new TriggerPlan(DISABLED_NEXT_TRIGGER_TIME, false, false);
        }
        return new TriggerPlan(nextTriggerTime, true, true);
    }

    /**
     * misfire 判定：迟到超过阈值且策略为 IGNORE 时跳过本次触发（FIRE_ONCE 等其他策略照常补跑一次）。
     */
    public boolean isMisfireIgnored(String misfireStrategy, Long expectedTriggerTime, long now) {
        if (expectedTriggerTime == null) {
            return false;
        }
        long lag = now - expectedTriggerTime;
        if (lag < runtimeProperties.getMisfireThresholdMs()) {
            return false;
        }
        return "IGNORE".equalsIgnoreCase(misfireStrategy != null ? misfireStrategy.trim() : "");
    }

    public record TriggerPlan(Long nextTriggerTime, Boolean triggerStatus, boolean fireNow) {
    }
}
