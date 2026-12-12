package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.models.entity.JobInfo;
import com.github.kevin.oasis.services.strategy.schedule.CronScheduleTypeStrategy;
import com.github.kevin.oasis.services.strategy.schedule.FixedDelayScheduleTypeStrategy;
import com.github.kevin.oasis.services.strategy.schedule.OnceScheduleTypeStrategy;
import com.github.kevin.oasis.services.strategy.schedule.ScheduleTypeStrategyRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 触发计划计算器单元测试（真实策略实现，不依赖 Spring/DB）。
 */
class TriggerPlanComputerTest {

    private TriggerPlanComputer computer;
    private SchedulerRuntimeProperties properties;

    @BeforeEach
    void setUp() {
        properties = new SchedulerRuntimeProperties();
        ScheduleTypeStrategyRegistry registry = new ScheduleTypeStrategyRegistry(List.of(
                new CronScheduleTypeStrategy(), new FixedDelayScheduleTypeStrategy(), new OnceScheduleTypeStrategy()));
        computer = new TriggerPlanComputer(registry, properties);
    }

    private JobInfo job(String type, String conf) {
        return JobInfo.builder().id(1L).status(true).scheduleType(type).scheduleConf(conf).build();
    }

    @Test
    void nullJobDisablesSchedule() {
        TriggerPlanComputer.TriggerPlan plan = computer.compute(null, System.currentTimeMillis());
        assertEquals(Long.MAX_VALUE, plan.nextTriggerTime());
        assertFalse(plan.fireNow());
        assertFalse(plan.triggerStatus());
    }

    @Test
    void disabledJobDisablesSchedule() {
        JobInfo info = job("CRON", "0 * * * * *");
        info.setStatus(false);
        TriggerPlanComputer.TriggerPlan plan = computer.compute(info, System.currentTimeMillis());
        assertEquals(Long.MAX_VALUE, plan.nextTriggerTime());
        assertFalse(plan.fireNow());
    }

    @Test
    void cronComputesFutureTrigger() {
        long now = System.currentTimeMillis();
        TriggerPlanComputer.TriggerPlan plan = computer.compute(job("CRON", "0 * * * * *"), now);
        assertTrue(plan.fireNow());
        assertTrue(plan.triggerStatus());
        assertTrue(plan.nextTriggerTime() > now);
        assertTrue(plan.nextTriggerTime() <= now + 60_000L);
    }

    @Test
    void fixedDelayComputesNowPlusDelay() {
        long now = System.currentTimeMillis();
        TriggerPlanComputer.TriggerPlan plan = computer.compute(job("FIXED_DELAY", "10s"), now);
        assertTrue(plan.fireNow());
        assertEquals(now + 10_000L, plan.nextTriggerTime());
    }

    @Test
    void onceFiresOnceThenDisables() {
        long now = System.currentTimeMillis();
        TriggerPlanComputer.TriggerPlan plan = computer.compute(job("ONCE", String.valueOf(now + 5_000)), now);
        assertTrue(plan.fireNow());
        assertEquals(Long.MAX_VALUE, plan.nextTriggerTime());
        assertFalse(plan.triggerStatus());
    }

    @Test
    void invalidCronDisablesInsteadOfFiring() {
        TriggerPlanComputer.TriggerPlan plan = computer.compute(job("CRON", "not-a-cron"), System.currentTimeMillis());
        assertEquals(Long.MAX_VALUE, plan.nextTriggerTime());
        assertFalse(plan.fireNow());
    }

    @Test
    void longOverdueCronStillSchedulesFutureTrigger() {
        // misfire 场景：即使预期触发时间已过去很久，下一次触发也必须落在未来（FIRE_ONCE 补跑一次），
        // 绝不能因为历史欠账把任务禁用。
        long now = System.currentTimeMillis();
        TriggerPlanComputer.TriggerPlan plan = computer.compute(job("CRON", "0 * * * * *"), now);
        assertTrue(plan.nextTriggerTime() > now);
        assertTrue(plan.fireNow());
    }

    @Test
    void misfireIgnoreOnlyWhenLagExceedsThreshold() {
        long now = System.currentTimeMillis();
        long threshold = properties.getMisfireThresholdMs();
        assertFalse(computer.isMisfireIgnored("IGNORE", now - threshold + 1, now));
        assertTrue(computer.isMisfireIgnored("IGNORE", now - threshold - 1, now));
        assertTrue(computer.isMisfireIgnored(" ignore ", now - threshold - 1, now));
        assertFalse(computer.isMisfireIgnored("FIRE_ONCE", now - threshold - 1, now));
        assertFalse(computer.isMisfireIgnored(null, now - threshold - 1, now));
        assertFalse(computer.isMisfireIgnored("IGNORE", null, now));
    }
}
