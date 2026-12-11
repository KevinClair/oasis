package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.DispatchQueueDao;
import com.github.kevin.oasis.dao.ExecutorNodeDao;
import com.github.kevin.oasis.dao.JobFireLogDao;
import com.github.kevin.oasis.dao.JobLogChunkDao;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 数据保留清理：
 * <ul>
 *   <li>终态 job_fire_log / job_log_chunk / dispatch_queue 超过保留天数后分批删除；</li>
 *   <li>长时间 OFFLINE 的 executor_node 记录按保留天数删除。</li>
 * </ul>
 * 删除操作幂等且多 admin 节点并发执行安全，无需分片抢占。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DataRetentionService {

    private static final long DAY_MILLIS = 24L * 60 * 60 * 1000;

    private final SchedulerRuntimeProperties runtimeProperties;
    private final JobFireLogDao jobFireLogDao;
    private final JobLogChunkDao jobLogChunkDao;
    private final DispatchQueueDao dispatchQueueDao;
    private final ExecutorNodeDao executorNodeDao;

    @Scheduled(fixedDelayString = "${oasis.scheduler.runtime.retention-cleanup-interval-ms:3600000}",
            initialDelayString = "${oasis.scheduler.runtime.retention-cleanup-initial-delay-ms:60000}")
    public void cleanupExpiredData() {
        if (!runtimeProperties.isEnabled() || runtimeProperties.getRetentionDays() <= 0) {
            return;
        }

        long now = System.currentTimeMillis();
        long cutoffMillis = now - runtimeProperties.getRetentionDays() * DAY_MILLIS;
        int batchSize = runtimeProperties.getRetentionCleanupBatchSize();

        purge("job_log_chunk", limit -> jobLogChunkDao.deleteBefore(cutoffMillis, limit), batchSize);
        purge("job_fire_log terminal", limit -> jobFireLogDao.deleteTerminalBefore(cutoffMillis, limit), batchSize);
        purge("dispatch_queue terminal", limit -> dispatchQueueDao.deleteTerminalBefore(cutoffMillis, limit), batchSize);

        long offlineBefore = now - runtimeProperties.getOfflineNodeRetentionDays() * DAY_MILLIS;
        purge("offline executor_node", limit -> executorNodeDao.deleteOfflineBefore(offlineBefore, limit), batchSize);
    }

    /**
     * 分批循环删除，避免单条大事务拖垮数据库。
     */
    private void purge(String name, BatchDelete delete, int batchSize) {
        int maxBatches = Math.max(1, runtimeProperties.getRetentionCleanupMaxBatches());
        int total = 0;
        try {
            for (int i = 0; i < maxBatches; i++) {
                int deleted = delete.apply(batchSize);
                total += deleted;
                if (deleted < batchSize) {
                    break;
                }
            }
            if (total > 0) {
                log.info("retention cleanup {} deleted {} rows", name, total);
            }
        } catch (Exception e) {
            log.error("retention cleanup {} failed", name, e);
        }
    }

    @FunctionalInterface
    private interface BatchDelete {

        int apply(int limit);
    }
}
