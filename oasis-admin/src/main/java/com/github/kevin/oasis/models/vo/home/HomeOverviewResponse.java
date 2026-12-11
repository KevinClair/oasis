package com.github.kevin.oasis.models.vo.home;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 首页调度运行概览。
 */
@Data
@Builder
public class HomeOverviewResponse {

    private Long totalJobs;

    private Long enabledJobs;

    private Long disabledJobs;

    /** 今日触发总数 */
    private Long todayTriggerCount;

    private Long todaySuccessCount;

    private Long todayFailedCount;

    /** 当前处于 RUNNING 的执行日志数 */
    private Long runningCount;

    /** dispatch_queue 待补偿总数（PENDING） */
    private Long queuePendingCount;

    /** dispatch_queue 已到期未处理数 */
    private Long queueDueCount;

    /** 今日告警事件数 */
    private Long todayAlarmCount;

    private Long schedulerTotalCount;

    private Long schedulerOnlineCount;

    private Long executorTotalCount;

    private Long executorOnlineCount;

    /** 近 24 小时触发趋势（按小时） */
    private List<TrendPoint> triggerTrend;

    /** 最近失败的任务 */
    private List<RecentFailedJob> recentFailedJobs;

    @Data
    @Builder
    public static class TrendPoint {

        /** 展示标签，如 "12-11 04:00" */
        private String hour;

        private Long hourMs;

        private Long count;
    }

    @Data
    @Builder
    public static class RecentFailedJob {

        private Long fireLogId;

        private Long jobId;

        private String jobName;

        private String status;

        private Long triggerTime;

        private String errorMessage;

        private String executorAddress;
    }
}
