package com.github.kevin.oasis.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 调度运行期配置
 */
@Data
@ConfigurationProperties(prefix = "oasis.scheduler.runtime")
public class SchedulerRuntimeProperties {

    /**
     * 是否启用 admin 调度扫描
     */
    private boolean enabled = true;

    /**
     * 调度扫描间隔（毫秒）
     */
    private long scanIntervalMs = 1000L;

    /**
     * @Scheduled 调度线程池大小。
     * 扫描、时间轮 tick、租约续租、心跳、告警等定时任务共享该池，
     * 因此必须大于 1，且所有定时任务内部禁止再做阻塞等待。
     */
    private int schedulingPoolSize = 8;

    /**
     * 任务触发线程池核心大小。触发管道（含执行器 HTTP 下发）在该池内执行，
     * 保证慢执行器不会阻塞调度线程。
     */
    private int triggerPoolSize = 32;

    /**
     * 任务触发线程池最大大小
     */
    private int triggerQueueCapacity = 4096;

    /**
     * 广播路由专用线程池核心大小。
     * 广播下发在 triggerExecutor 内等待子任务完成，子任务必须使用独立池，
     * 否则触发池满载时会出现"父任务等子任务"的自死锁。
     */
    private int broadcastPoolSize = 16;

    /**
     * 广播路由专用线程池队列容量
     */
    private int broadcastQueueCapacity = 1024;

    /**
     * dispatch_queue 补偿重试线程池核心大小
     */
    private int retryPoolSize = 8;

    /**
     * dispatch_queue 补偿重试线程池队列容量
     */
    private int retryQueueCapacity = 2048;

    /**
     * 每次扫描最多捞取多少任务
     */
    private int scanLimit = 100;

    /**
     * 是否启用独立时间轮调度组件。
     * 关闭后退化为“分片扫描 + CAS 抢占”的兜底模式。
     */
    private boolean timeWheelEnabled = true;

    /**
     * 时间轮 tick 间隔（毫秒）。
     */
    private long timeWheelTickMs = 1000L;

    /**
     * 时间轮槽位数量。
     */
    private int timeWheelSlotCount = 120;

    /**
     * 时间轮预加载间隔（毫秒）。
     */
    private long timeWheelPreloadIntervalMs = 1000L;

    /**
     * 预加载窗口（毫秒）：仅将未来窗口内任务放入时间轮。
     */
    private long timeWheelPreloadWindowMs = 60_000L;

    /**
     * 预加载批次大小。
     */
    private int timeWheelPreloadBatchSize = 2000;

    /**
     * 调度分片总数（需与 job_schedule.shard_id 取值一致）
     */
    private int shardCount = 128;

    /**
     * 是否启用 shard_lease 租约调度。
     * 关闭后退化为“全节点扫描 + CAS 抢占”。
     */
    private boolean shardLeaseEnabled = true;

    /**
     * 租约续租/分配间隔（毫秒）。
     */
    private long shardLeaseRenewIntervalMs = 1000L;

    /**
     * 租约有效期（毫秒）。
     */
    private long shardLeaseDurationMs = 5000L;

    /**
     * scheduler_node 心跳间隔（毫秒）。
     */
    private long schedulerNodeHeartbeatIntervalMs = 1000L;

    /**
     * 调度节点心跳超时阈值（毫秒）。
     */
    private long schedulerNodeHeartbeatTimeoutMs = 5000L;

    /**
     * 调度节点对外端口（仅写入 scheduler_node 表用于可观测性）。
     */
    private int schedulerNodePort = 8080;

    /**
     * 可选固定节点ID。
     * 未配置时默认使用 host:port，避免每次重启生成新节点记录。
     */
    private String schedulerNodeId;

    /**
     * 执行器心跳超时阈值（毫秒）
     */
    private long executorHeartbeatTimeoutMs = 10_000L;

    /**
     * 执行器离线检查间隔（毫秒）
     */
    private long executorOfflineCheckIntervalMs = 5000L;

    /**
     * 执行器下发连接超时（毫秒）
     */
    private int invokeConnectTimeoutMs = 1000;

    /**
     * 执行器下发读超时（毫秒）
     */
    private int invokeReadTimeoutMs = 5000;

    /**
     * 执行器下发 IO 线程池核心大小。
     * 触发线程池 + 重试线程池会并发等待下发结果，IO 池需足够大以匹配峰值并发。
     */
    private int invokePoolSize = 64;

    /**
     * 执行器下发 HTTP 连接池最大连接数
     */
    private int invokeHttpMaxConnections = 200;

    /**
     * 执行器下发 HTTP 连接池每路由最大连接数
     */
    private int invokeHttpMaxConnectionsPerRoute = 100;

    /**
     * 执行器默认 context path
     */
    private String executorContextPath = "/oasis-executor";

    /**
     * 是否开启执行器接口 HMAC 鉴权
     */
    private boolean executorAuthEnabled = true;

    /**
     * 执行器请求时间偏移容忍值（毫秒）
     */
    private long executorAuthClockSkewMs = 30_000L;

    /**
     * nonce 过期时间（毫秒）
     */
    private long executorAuthNonceExpireMs = 120_000L;

    /**
     * nonce 本地缓存上限
     */
    private int executorAuthNonceMaxSize = 20_000;

    /**
     * dispatch_queue 异步重试开关
     */
    private boolean dispatchRetryEnabled = true;

    /**
     * dispatch_queue 扫描间隔（毫秒）
     */
    private long dispatchRetryIntervalMs = 1000L;

    /**
     * 每次最多处理多少条重试任务
     */
    private int dispatchRetryBatchSize = 100;

    /**
     * 重试下发时同一应用允许的最大并发数，避免单个应用的失败风暴打垮其执行器
     */
    private int retryMaxConcurrentPerApp = 4;

    /**
     * 重试基础退避时长（毫秒）
     */
    private long dispatchRetryBackoffMs = 3000L;

    /**
     * 重试最大退避时长（毫秒）
     */
    private long dispatchRetryMaxBackoffMs = 60000L;

    /** 错失触发阈值（毫秒）。超过此值视为 misfire，按 misfire_strategy 处理 */
    private long misfireThresholdMs = 60_000L;

    /**
     * 执行日志看门狗扫描间隔（毫秒）
     */
    private long fireLogWatchdogIntervalMs = 30_000L;

    /**
     * 执行日志看门狗宽限时间（毫秒）。
     * RUNNING 日志在“任务超时时间 + 该宽限”之后仍未回调，才判定为 TIMEOUT。
     */
    private long fireLogWatchdogGraceMs = 60_000L;

    /**
     * PENDING 日志在无补偿队列记录时，超过该时长（毫秒）判定为下发中断。
     */
    private long fireLogPendingDeadlineMs = 300_000L;

    /**
     * 失败告警扫描间隔（毫秒）
     */
    private long alarmScanIntervalMs = 30_000L;

    /**
     * 单次告警扫描最多处理的失败日志条数。
     * 达到上限时按最后一条的 update_time 续扫，保证失败风暴下不丢告警、不打爆内存。
     */
    private int alarmScanLimit = 2000;

    /**
     * 告警通知投递间隔（毫秒）
     */
    private long alarmNotifyIntervalMs = 10_000L;

    /**
     * 数据保留天数。超过该天数的终端状态数据会被定期清理；<=0 表示关闭自动清理。
     */
    private int retentionDays = 30;

    /**
     * 数据清理任务单批删除的行数
     */
    private int retentionCleanupBatchSize = 500;

    /**
     * 数据清理任务每张表每次最多执行的删除批次数，防止大表积压时清理任务长时间占用调度线程
     */
    private int retentionCleanupMaxBatches = 100;

    /**
     * OFFLINE 状态的执行器节点保留天数
     */
    private int offlineNodeRetentionDays = 7;
}
