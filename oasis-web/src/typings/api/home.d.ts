declare namespace Api {
  namespace Home {
    interface TrendPoint {
      /** 展示标签，如 "12-11 04:00" */
      hour: string;
      hourMs: number;
      count: number;
    }

    interface RecentFailedJob {
      fireLogId: number;
      jobId: number;
      jobName: string;
      status: string;
      triggerTime: number;
      errorMessage: string | null;
      executorAddress: string | null;
    }

    interface HomeOverview {
      totalJobs: number;
      enabledJobs: number;
      disabledJobs: number;
      todayTriggerCount: number;
      todaySuccessCount: number;
      todayFailedCount: number;
      runningCount: number;
      queuePendingCount: number;
      queueDueCount: number;
      todayAlarmCount: number;
      schedulerTotalCount: number;
      schedulerOnlineCount: number;
      executorTotalCount: number;
      executorOnlineCount: number;
      triggerTrend: TrendPoint[];
      recentFailedJobs: RecentFailedJob[];
    }
  }
}
