package com.github.kevin.oasis.global.metrics;

import com.github.kevin.oasis.dao.DispatchQueueDao;
import com.github.kevin.oasis.dao.ExecutorNodeDao;
import com.github.kevin.oasis.models.vo.common.StatusCountVO;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 调度指标回归：计数/计时标签正确，DB gauge 读库且故障时降级为 NaN 不拖垮抓取。
 */
@ExtendWith(MockitoExtension.class)
class SchedulerMetricsTest {

    @Mock
    private DispatchQueueDao dispatchQueueDao;
    @Mock
    private ExecutorNodeDao executorNodeDao;

    private SimpleMeterRegistry registry;
    private SchedulerMetrics metrics;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        metrics = new SchedulerMetrics(registry, dispatchQueueDao, executorNodeDao);
    }

    private double gauge(String name) {
        return registry.get(name).gauge().value();
    }

    @Test
    void recordTriggerSeparatesSuccessAndFailure() {
        metrics.recordTrigger(true, TimeUnit.MILLISECONDS.toNanos(12));
        metrics.recordTrigger(false, TimeUnit.MILLISECONDS.toNanos(30));
        metrics.recordTrigger(true, TimeUnit.MILLISECONDS.toNanos(8));

        assertEquals(2.0, registry.get(SchedulerMetrics.TRIGGER_TOTAL).tag("result", "success").counter().count());
        assertEquals(1.0, registry.get(SchedulerMetrics.TRIGGER_TOTAL).tag("result", "failure").counter().count());
        assertEquals(2L, registry.get(SchedulerMetrics.TRIGGER_LATENCY).tag("result", "success").timer().count());
        assertEquals(20.0, registry.get(SchedulerMetrics.TRIGGER_LATENCY).tag("result", "success").timer()
                .totalTime(TimeUnit.MILLISECONDS), 0.001);
    }

    @Test
    void queueGaugesReadFromDao() {
        when(dispatchQueueDao.countByStatus(eq("PENDING"))).thenReturn(7L);
        when(dispatchQueueDao.countDuePending(anyLong())).thenReturn(3L);

        assertEquals(7.0, gauge(SchedulerMetrics.DISPATCH_QUEUE_SIZE));
        assertEquals(3.0, gauge(SchedulerMetrics.RETRY_QUEUE_SIZE));
    }

    @Test
    void executorOnlineCountsOnlyOnlineNodes() {
        when(executorNodeDao.countGroupByStatus()).thenReturn(List.of(
                StatusCountVO.builder().status("ONLINE").count(4L).build(),
                StatusCountVO.builder().status("OFFLINE").count(9L).build()));

        assertEquals(4.0, gauge(SchedulerMetrics.EXECUTOR_ONLINE));
    }

    @Test
    void heartbeatLatencyReflectsLatestOnlineHeartbeat() {
        long now = System.currentTimeMillis();
        when(executorNodeDao.selectMaxHeartbeatTimeByStatus(eq("ONLINE"))).thenReturn(now - 5000);

        double latency = gauge(SchedulerMetrics.EXECUTOR_HEARTBEAT_LATENCY);
        assertTrue(latency >= 5000 && latency < 15000, "latency should be ~5000ms, was " + latency);
    }

    @Test
    void heartbeatLatencyIsNaNWithoutOnlineNodes() {
        when(executorNodeDao.selectMaxHeartbeatTimeByStatus(eq("ONLINE"))).thenReturn(null);

        assertTrue(Double.isNaN(gauge(SchedulerMetrics.EXECUTOR_HEARTBEAT_LATENCY)));
    }

    @Test
    void dbFailureDegradesToNaNInsteadOfBreakingScrape() {
        when(dispatchQueueDao.countByStatus(eq("PENDING"))).thenThrow(new DataAccessResourceFailureException("db down"));
        when(dispatchQueueDao.countDuePending(anyLong())).thenThrow(new DataAccessResourceFailureException("db down"));
        when(executorNodeDao.countGroupByStatus()).thenThrow(new DataAccessResourceFailureException("db down"));
        when(executorNodeDao.selectMaxHeartbeatTimeByStatus(eq("ONLINE"))).thenThrow(new DataAccessResourceFailureException("db down"));

        assertTrue(Double.isNaN(gauge(SchedulerMetrics.DISPATCH_QUEUE_SIZE)));
        assertTrue(Double.isNaN(gauge(SchedulerMetrics.RETRY_QUEUE_SIZE)));
        assertTrue(Double.isNaN(gauge(SchedulerMetrics.EXECUTOR_ONLINE)));
        assertTrue(Double.isNaN(gauge(SchedulerMetrics.EXECUTOR_HEARTBEAT_LATENCY)));
    }

    @Test
    void nullCountDegradesToNaN() {
        when(dispatchQueueDao.countByStatus(eq("PENDING"))).thenReturn(null);

        assertTrue(Double.isNaN(gauge(SchedulerMetrics.DISPATCH_QUEUE_SIZE)));
    }

    @Test
    void tickLagGaugeClampsNegativeAndUpdates() {
        assertEquals(0.0, gauge(SchedulerMetrics.TIMEWHEEL_TICK_LAG));

        metrics.setTimewheelTickLagMs(150);
        assertEquals(150.0, gauge(SchedulerMetrics.TIMEWHEEL_TICK_LAG));

        metrics.setTimewheelTickLagMs(-20);
        assertEquals(0.0, gauge(SchedulerMetrics.TIMEWHEEL_TICK_LAG));
    }

    @Test
    void shardLeaseHolderGaugeIsBinary() {
        assertEquals(0.0, gauge(SchedulerMetrics.SHARD_LEASE_HOLDER));

        metrics.setShardLeaseHolder(true);
        assertEquals(1.0, gauge(SchedulerMetrics.SHARD_LEASE_HOLDER));

        metrics.setShardLeaseHolder(false);
        assertEquals(0.0, gauge(SchedulerMetrics.SHARD_LEASE_HOLDER));
    }
}
