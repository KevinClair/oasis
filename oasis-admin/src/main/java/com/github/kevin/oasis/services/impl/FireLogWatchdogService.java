package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.JobFireLogDao;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 执行日志看门狗：
 * <ul>
 *   <li>RUNNING 超过“任务超时 + 宽限”仍未回调 → 标记 TIMEOUT；</li>
 *   <li>PENDING 超过期限且没有 dispatch_queue 补偿记录 → 标记 FAILED。</li>
 * </ul>
 * 兜底执行器崩溃、回调丢失等场景，保证阻塞策略与告警链路不被永久卡住的日志拖垮。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class FireLogWatchdogService {

    private final SchedulerRuntimeProperties runtimeProperties;
    private final JobFireLogDao jobFireLogDao;

    @Scheduled(fixedDelayString = "${oasis.scheduler.runtime.fire-log-watchdog-interval-ms:30000}")
    public void sweep() {
        if (!runtimeProperties.isEnabled()) {
            return;
        }

        long now = System.currentTimeMillis();
        try {
            int timedOut = jobFireLogDao.markTimeoutRunning(now, runtimeProperties.getFireLogWatchdogGraceMs());
            if (timedOut > 0) {
                log.info("fire log watchdog marked {} running logs as TIMEOUT", timedOut);
            }
        } catch (Exception e) {
            log.error("fire log watchdog mark timeout failed", e);
        }

        try {
            long deadline = now - runtimeProperties.getFireLogPendingDeadlineMs();
            int failed = jobFireLogDao.markStalePending(deadline);
            if (failed > 0) {
                log.info("fire log watchdog marked {} pending logs as FAILED", failed);
            }
        } catch (Exception e) {
            log.error("fire log watchdog mark stale pending failed", e);
        }
    }
}
