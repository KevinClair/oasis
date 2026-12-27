package com.github.kevin.oasis.global.metrics;

import com.github.kevin.oasis.dao.DispatchQueueDao;
import com.github.kevin.oasis.dao.ExecutorNodeDao;
import com.github.kevin.oasis.models.vo.common.StatusCountVO;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * 调度平台核心指标（issue #12）。
 *
 * <ul>
 *   <li>oasis_trigger_total{result}：触发次数（成功/失败），仅统计主触发管道，重试下发不计入；</li>
 *   <li>oasis_trigger_latency{result}：触发耗时 Timer（阻塞策略检查 + 下发 + 状态落库）；</li>
 *   <li>oasis_dispatch_queue_size：dispatch_queue 中 PENDING 补偿记录数；</li>
 *   <li>oasis_retry_queue_size：已到重试时间（next_retry_time &lt;= now）的待重试积压；</li>
 *   <li>oasis_executor_online：ONLINE 执行器节点数；</li>
 *   <li>oasis_executor_heartbeat_latency：ONLINE 节点最新心跳距今毫秒数（心跳管道延迟）；</li>
 *   <li>oasis_timewheel_tick_lag：时间轮实际 tick 相对配置间隔的滞后毫秒数；</li>
 *   <li>oasis_shard_lease_holder：本节点是否持有分片租约（1/0）。</li>
 * </ul>
 *
 * DB 类 gauge 在抓取时执行轻量索引查询（COUNT/MAX），查询失败返回 NaN 而非拖垮抓取；
 * 状态类 gauge 由调度组件在 tick/续租时更新，抓取零开销。
 * JVM 指标（内存/GC/线程等）由 Spring Boot 内置 binder 自动注册，无需在此重复。
 */
@Component
@Slf4j
public class SchedulerMetrics {

    public static final String TRIGGER_TOTAL = "oasis_trigger_total";
    public static final String TRIGGER_LATENCY = "oasis_trigger_latency";
    public static final String DISPATCH_QUEUE_SIZE = "oasis_dispatch_queue_size";
    public static final String RETRY_QUEUE_SIZE = "oasis_retry_queue_size";
    public static final String EXECUTOR_ONLINE = "oasis_executor_online";
    public static final String EXECUTOR_HEARTBEAT_LATENCY = "oasis_executor_heartbeat_latency";
    public static final String TIMEWHEEL_TICK_LAG = "oasis_timewheel_tick_lag";
    public static final String SHARD_LEASE_HOLDER = "oasis_shard_lease_holder";

    private static final String TAG_RESULT = "result";
    private static final String RESULT_SUCCESS = "success";
    private static final String RESULT_FAILURE = "failure";

    private final Counter triggerSuccess;
    private final Counter triggerFailure;
    private final Timer triggerLatencySuccess;
    private final Timer triggerLatencyFailure;

    private final AtomicLong timewheelTickLagMs = new AtomicLong(0);
    private final AtomicLong shardLeaseHolder = new AtomicLong(0);

    public SchedulerMetrics(MeterRegistry registry, DispatchQueueDao dispatchQueueDao, ExecutorNodeDao executorNodeDao) {
        this.triggerSuccess = Counter.builder(TRIGGER_TOTAL)
                .tag(TAG_RESULT, RESULT_SUCCESS)
                .description("任务触发次数")
                .register(registry);
        this.triggerFailure = Counter.builder(TRIGGER_TOTAL)
                .tag(TAG_RESULT, RESULT_FAILURE)
                .description("任务触发次数")
                .register(registry);
        this.triggerLatencySuccess = Timer.builder(TRIGGER_LATENCY)
                .tag(TAG_RESULT, RESULT_SUCCESS)
                .description("任务触发耗时")
                .register(registry);
        this.triggerLatencyFailure = Timer.builder(TRIGGER_LATENCY)
                .tag(TAG_RESULT, RESULT_FAILURE)
                .description("任务触发耗时")
                .register(registry);

        Gauge.builder(DISPATCH_QUEUE_SIZE, gaugeSupplier(() -> dispatchQueueDao.countByStatus("PENDING")))
                .description("dispatch_queue PENDING 记录数")
                .register(registry);
        Gauge.builder(RETRY_QUEUE_SIZE, gaugeSupplier(() -> dispatchQueueDao.countDuePending(System.currentTimeMillis())))
                .description("已到重试时间的待重试积压")
                .register(registry);
        Gauge.builder(EXECUTOR_ONLINE, gaugeSupplier(() -> countOnlineExecutors(executorNodeDao)))
                .description("ONLINE 执行器节点数")
                .register(registry);
        //  gauge 数值单位为毫秒；不加 baseUnit 后缀，保持与 issue 约定的指标名完全一致
        Gauge.builder(EXECUTOR_HEARTBEAT_LATENCY, gaugeSupplier(() -> heartbeatLatencyMs(executorNodeDao)))
                .description("ONLINE 节点最新心跳距今毫秒数（ms）")
                .register(registry);
        Gauge.builder(TIMEWHEEL_TICK_LAG, timewheelTickLagMs, AtomicLong::doubleValue)
                .description("时间轮 tick 滞后毫秒数（ms）")
                .register(registry);
        Gauge.builder(SHARD_LEASE_HOLDER, shardLeaseHolder, AtomicLong::doubleValue)
                .description("本节点是否持有分片租约：1-持有，0-未持有")
                .register(registry);
    }

    /**
     * 记录一次主触发管道结果（重试下发不经过此方法）。
     */
    public void recordTrigger(boolean success, long durationNanos) {
        if (success) {
            triggerSuccess.increment();
            triggerLatencySuccess.record(durationNanos, TimeUnit.NANOSECONDS);
        } else {
            triggerFailure.increment();
            triggerLatencyFailure.record(durationNanos, TimeUnit.NANOSECONDS);
        }
    }

    public void setTimewheelTickLagMs(long lagMs) {
        timewheelTickLagMs.set(Math.max(0, lagMs));
    }

    public void setShardLeaseHolder(boolean holdsLease) {
        shardLeaseHolder.set(holdsLease ? 1 : 0);
    }

    private static double countOnlineExecutors(ExecutorNodeDao executorNodeDao) {
        List<StatusCountVO> counts = executorNodeDao.countGroupByStatus();
        if (counts == null) {
            return 0;
        }
        return counts.stream()
                .filter(c -> "ONLINE".equals(c.getStatus()) && c.getCount() != null)
                .mapToLong(StatusCountVO::getCount)
                .sum();
    }

    private static double heartbeatLatencyMs(ExecutorNodeDao executorNodeDao) {
        Long latest = executorNodeDao.selectMaxHeartbeatTimeByStatus("ONLINE");
        if (latest == null) {
            return Double.NaN;
        }
        return Math.max(0, System.currentTimeMillis() - latest);
    }

    /**
     * DB 查询失败（如数据库抖动）时返回 NaN，保证 /actuator/prometheus 仍可抓取其余指标。
     */
    private static Supplier<Number> gaugeSupplier(Supplier<Number> delegate) {
        return () -> {
            try {
                Number value = delegate.get();
                return value == null ? Double.NaN : value;
            } catch (Exception e) {
                log.debug("scheduler metrics gauge query failed: {}", e.getMessage());
                return Double.NaN;
            }
        };
    }
}
