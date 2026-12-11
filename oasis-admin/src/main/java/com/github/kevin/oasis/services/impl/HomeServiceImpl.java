package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.dao.DispatchQueueDao;
import com.github.kevin.oasis.dao.ExecutorNodeDao;
import com.github.kevin.oasis.dao.JobAlarmEventDao;
import com.github.kevin.oasis.dao.JobFireLogDao;
import com.github.kevin.oasis.dao.JobInfoDao;
import com.github.kevin.oasis.dao.SchedulerNodeDao;
import com.github.kevin.oasis.models.vo.common.StatusCountVO;
import com.github.kevin.oasis.models.vo.home.HomeOverviewResponse;
import com.github.kevin.oasis.models.vo.home.HomeRecentFailedVO;
import com.github.kevin.oasis.models.vo.home.HomeTrendPointVO;
import com.github.kevin.oasis.services.HomeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 首页调度运行概览服务。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HomeServiceImpl implements HomeService {

    private static final long HOUR_MILLIS = 3_600_000L;
    private static final int TREND_HOURS = 24;
    private static final int RECENT_FAILED_LIMIT = 8;

    private static final DateTimeFormatter TODAY_LABEL = DateTimeFormatter.ofPattern("HH:00");
    private static final DateTimeFormatter CROSS_DAY_LABEL = DateTimeFormatter.ofPattern("MM-dd HH:00");

    private final JobInfoDao jobInfoDao;
    private final JobFireLogDao jobFireLogDao;
    private final SchedulerNodeDao schedulerNodeDao;
    private final ExecutorNodeDao executorNodeDao;
    private final DispatchQueueDao dispatchQueueDao;
    private final JobAlarmEventDao jobAlarmEventDao;

    @Override
    public HomeOverviewResponse getOverview() {
        long now = System.currentTimeMillis();
        long todayStart = startOfToday(now);

        Map<String, Long> todayCounts = toCountMap(jobFireLogDao.countGroupByStatusSince(todayStart));
        Map<String, Long> schedulerCounts = toCountMap(schedulerNodeDao.countGroupByStatus());
        Map<String, Long> executorCounts = toCountMap(executorNodeDao.countGroupByStatus());

        long totalJobs = defaultLong(jobInfoDao.countTotal());
        long enabledJobs = defaultLong(jobInfoDao.countEnabled());

        return HomeOverviewResponse.builder()
                .totalJobs(totalJobs)
                .enabledJobs(enabledJobs)
                .disabledJobs(Math.max(0, totalJobs - enabledJobs))
                .todayTriggerCount(sumOf(todayCounts))
                .todaySuccessCount(valueOf(todayCounts, "SUCCESS"))
                .todayFailedCount(valueOf(todayCounts, "FAILED") + valueOf(todayCounts, "TIMEOUT"))
                .runningCount(defaultLong(jobFireLogDao.countByStatus("RUNNING")))
                .queuePendingCount(defaultLong(dispatchQueueDao.countByStatus("PENDING")))
                .queueDueCount(defaultLong(dispatchQueueDao.countDuePending(now)))
                .todayAlarmCount(defaultLong(jobAlarmEventDao.countSince(todayStart)))
                .schedulerTotalCount(sumOf(schedulerCounts))
                .schedulerOnlineCount(valueOf(schedulerCounts, "ONLINE"))
                .executorTotalCount(sumOf(executorCounts))
                .executorOnlineCount(valueOf(executorCounts, "ONLINE"))
                .triggerTrend(buildTriggerTrend(jobFireLogDao.selectHourlyTriggerCount(now - (TREND_HOURS - 1) * HOUR_MILLIS), now))
                .recentFailedJobs(convertRecentFailed(jobFireLogDao.selectRecentFailed(RECENT_FAILED_LIMIT)))
                .build();
    }

    private List<HomeOverviewResponse.TrendPoint> buildTriggerTrend(List<HomeTrendPointVO> rows, long now) {
        Map<Long, Long> countByHour = rows.stream()
                .collect(Collectors.toMap(HomeTrendPointVO::getHourMs, row -> defaultLong(row.getCount()), (a, b) -> a));

        long firstHourMs = (now / HOUR_MILLIS) * HOUR_MILLIS - (TREND_HOURS - 1) * HOUR_MILLIS;
        List<HomeOverviewResponse.TrendPoint> points = new ArrayList<>(TREND_HOURS);
        for (int i = 0; i < TREND_HOURS; i++) {
            long hourMs = firstHourMs + i * HOUR_MILLIS;
            points.add(HomeOverviewResponse.TrendPoint.builder()
                    .hourMs(hourMs)
                    .hour(labelOfHour(hourMs, now))
                    .count(countByHour.getOrDefault(hourMs, 0L))
                    .build());
        }
        return points;
    }

    private String labelOfHour(long hourMs, long now) {
        ZoneId zone = ZoneId.systemDefault();
        Instant hour = Instant.ofEpochMilli(hourMs);
        if (hourMs >= startOfToday(now)) {
            return TODAY_LABEL.format(hour.atZone(zone));
        }
        return CROSS_DAY_LABEL.format(hour.atZone(zone));
    }

    private long startOfToday(long now) {
        return Instant.ofEpochMilli(now)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli();
    }

    private List<HomeOverviewResponse.RecentFailedJob> convertRecentFailed(List<HomeRecentFailedVO> rows) {
        if (rows == null) {
            return List.of();
        }
        return rows.stream()
                .map(row -> HomeOverviewResponse.RecentFailedJob.builder()
                        .fireLogId(row.getFireLogId())
                        .jobId(row.getJobId())
                        .jobName(row.getJobName())
                        .status(row.getStatus())
                        .triggerTime(row.getTriggerTime())
                        .errorMessage(row.getErrorMessage())
                        .executorAddress(row.getExecutorAddress())
                        .build())
                .collect(Collectors.toList());
    }

    private Map<String, Long> toCountMap(List<StatusCountVO> rows) {
        if (rows == null) {
            return Map.of();
        }
        return rows.stream()
                .filter(row -> row.getStatus() != null)
                .collect(Collectors.toMap(StatusCountVO::getStatus, row -> defaultLong(row.getCount()), (a, b) -> a));
    }

    private long sumOf(Map<String, Long> counts) {
        return counts.values().stream().mapToLong(Long::longValue).sum();
    }

    private long valueOf(Map<String, Long> counts, String status) {
        return counts.getOrDefault(status, 0L);
    }

    private long defaultLong(Long value) {
        return value == null ? 0L : value;
    }
}
