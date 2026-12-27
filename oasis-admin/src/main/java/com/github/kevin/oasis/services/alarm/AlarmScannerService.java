package com.github.kevin.oasis.services.alarm;

import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.*;
import com.github.kevin.oasis.models.entity.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 告警扫描器：扫描失败/超时的执行日志，按告警策略生成告警事件。
 * <p>
 * 失败风暴防护：
 * <ul>
 *   <li>jobInfo / 告警策略 / 应用模板按扫描批次批量预加载，避免逐条 N+1 打库；</li>
 *   <li>单轮扫描条数有上限，达到上限时从最后一条的 update_time 续扫，不丢告警；</li>
 *   <li>同一 job 的静默期在单轮内只查询一次，产生事件后本轮直接视为静默。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AlarmScannerService {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final SchedulerRuntimeProperties runtimeProperties;
    private final JobFireLogDao jobFireLogDao;
    private final JobInfoDao jobInfoDao;
    private final JobAlarmPolicyDao jobAlarmPolicyDao;
    private final AppAlarmTemplateDao appAlarmTemplateDao;
    private final JobAlarmEventDao jobAlarmEventDao;

    private volatile long lastScanTime = -1L;

    @Scheduled(fixedDelayString = "${oasis.scheduler.runtime.alarm-scan-interval-ms:30000}")
    public void scanFailedJobs() {
        if (!runtimeProperties.isEnabled()) {
            return;
        }

        long now = System.currentTimeMillis();
        if (lastScanTime < 0) {
            // 首次运行（含节点重启）：回看两个扫描周期，弥补停机窗口内可能漏掉的失败日志。
            lastScanTime = now - Math.max(runtimeProperties.getAlarmScanIntervalMs() * 2, 30_000L);
        }
        long since = lastScanTime;

        int limit = Math.max(1, runtimeProperties.getAlarmScanLimit());
        List<JobFireLog> failedLogs = jobFireLogDao.selectFailedSince(since, limit);
        if (failedLogs == null || failedLogs.isEmpty()) {
            lastScanTime = now;
            return;
        }

        Map<Long, JobInfo> jobInfoMap = batchLoadJobInfo(failedLogs);
        Map<Long, JobAlarmPolicy> policyMap = batchLoadPolicies(failedLogs);
        Map<String, AppAlarmTemplate> templateMap = batchLoadTemplates(jobInfoMap);
        Map<Long, Boolean> quietCache = new HashMap<>();

        for (JobFireLog fireLog : failedLogs) {
            try {
                processFailedLog(fireLog, now, jobInfoMap, policyMap, templateMap, quietCache);
            } catch (Exception e) {
                log.error("process alarm for fireLog failed, fireLogId={}", fireLog.getId(), e);
            }
        }

        if (failedLogs.size() >= limit) {
            // 达到上限：从最后一条的 update_time 续扫（>= 边界重取，事件唯一约束兜底去重），
            // 避免把未处理的失败日志直接丢掉。
            JobFireLog last = failedLogs.get(failedLogs.size() - 1);
            lastScanTime = last.getUpdateTime() != null
                    ? last.getUpdateTime().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    : now;
            log.warn("alarm scan hit limit {}, continue from last update_time={}", limit, lastScanTime);
        } else {
            lastScanTime = now;
        }
    }

    private Map<Long, JobInfo> batchLoadJobInfo(List<JobFireLog> logs) {
        List<Long> jobIds = logs.stream().map(JobFireLog::getJobId).filter(Objects::nonNull).distinct()
                .collect(Collectors.toList());
        if (jobIds.isEmpty()) {
            return Map.of();
        }
        List<JobInfo> infos = jobInfoDao.selectByIds(jobIds);
        return infos == null ? Map.of()
                : infos.stream().collect(Collectors.toMap(JobInfo::getId, Function.identity(), (a, b) -> a));
    }

    private Map<Long, JobAlarmPolicy> batchLoadPolicies(List<JobFireLog> logs) {
        List<Long> jobIds = logs.stream().map(JobFireLog::getJobId).filter(Objects::nonNull).distinct()
                .collect(Collectors.toList());
        if (jobIds.isEmpty()) {
            return Map.of();
        }
        List<JobAlarmPolicy> policies = jobAlarmPolicyDao.selectByJobIds(jobIds);
        return policies == null ? Map.of()
                : policies.stream().collect(Collectors.toMap(JobAlarmPolicy::getJobId, Function.identity(), (a, b) -> a));
    }

    private Map<String, AppAlarmTemplate> batchLoadTemplates(Map<Long, JobInfo> jobInfoMap) {
        List<String> appCodes = jobInfoMap.values().stream().map(JobInfo::getAppCode)
                .filter(Objects::nonNull).distinct().collect(Collectors.toList());
        if (appCodes.isEmpty()) {
            return Map.of();
        }
        List<AppAlarmTemplate> templates = appAlarmTemplateDao.selectByAppCodes(appCodes);
        return templates == null ? Map.of()
                : templates.stream().collect(Collectors.toMap(AppAlarmTemplate::getAppCode, Function.identity(), (a, b) -> a));
    }

    private void processFailedLog(JobFireLog fireLog, long now,
                                  Map<Long, JobInfo> jobInfoMap,
                                  Map<Long, JobAlarmPolicy> policyMap,
                                  Map<String, AppAlarmTemplate> templateMap,
                                  Map<Long, Boolean> quietCache) {
        Long jobId = fireLog.getJobId();
        JobInfo jobInfo = jobInfoMap.get(jobId);
        if (jobInfo == null) {
            return;
        }

        // 确定告警策略：优先使用 job 级策略，否则继承 app 级模板
        JobAlarmPolicy policy = policyMap.get(jobId);
        AppAlarmTemplate template = null;

        if (policy != null && Boolean.TRUE.equals(policy.getEnabled())) {
            if (Boolean.TRUE.equals(policy.getInheritAppTemplate())) {
                template = templateMap.get(jobInfo.getAppCode());
            }
        } else {
            template = templateMap.get(jobInfo.getAppCode());
        }

        // 检查告警是否启用
        boolean enabled = policy != null && Boolean.TRUE.equals(policy.getEnabled())
                || (template != null && Boolean.TRUE.equals(template.getEnabled()));
        if (!enabled) {
            return;
        }

        // 静默期检查：同一 job 单轮只查一次；本轮已产生事件则直接视为静默
        final AppAlarmTemplate quietTemplate = template;
        boolean quiet = quietCache.computeIfAbsent(jobId, id -> isInQuietPeriod(id, now, policy, quietTemplate));
        if (quiet) {
            return;
        }

        // 构建告警内容
        String title = "任务执行失败 - " + jobInfo.getJobName();
        long triggerTime = fireLog.getTriggerTime() != null ? fireLog.getTriggerTime() : now;
        String content = String.format(
                "应用: %s\n任务: %s\nHandler: %s\n执行日志ID: %d\n触发时间: %s\n失败原因: %s",
                jobInfo.getAppCode(),
                jobInfo.getJobName(),
                jobInfo.getHandlerName(),
                fireLog.getId(),
                TIME_FORMATTER.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(triggerTime), ZoneId.systemDefault())),
                fireLog.getErrorMessage() != null ? fireLog.getErrorMessage() : "未知"
        );

        // 创建告警事件
        JobAlarmEvent event = JobAlarmEvent.builder()
                .jobId(jobId)
                .fireLogId(fireLog.getId())
                .alarmType("FAILED")
                .alarmContent(content)
                .notifyStatus("PENDING")
                .triggerTime(now)
                .build();
        try {
            jobAlarmEventDao.insert(event);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // fire_log_id 唯一约束兜底：其他节点已为同一执行日志创建过告警事件。
            log.info("duplicate alarm event skipped, jobId={}, fireLogId={}", jobId, fireLog.getId());
            quietCache.put(jobId, Boolean.TRUE);
            return;
        }

        quietCache.put(jobId, Boolean.TRUE);
        log.info("alarm event created, jobId={}, fireLogId={}, title={}", jobId, fireLog.getId(), title);
    }

    private boolean isInQuietPeriod(Long jobId, long now, JobAlarmPolicy policy, AppAlarmTemplate template) {
        // 获取静默期（分钟）
        int quietMinutes = 10;
        if (policy != null && policy.getQuietPeriodMinutes() != null) {
            quietMinutes = policy.getQuietPeriodMinutes();
        } else if (template != null) {
            quietMinutes = template.getQuietPeriodMinutes();
        }

        long quietMs = quietMinutes * 60_000L;
        JobAlarmEvent latestEvent = jobAlarmEventDao.selectLatestByJobId(jobId);
        if (latestEvent == null) {
            return false;
        }

        return (now - latestEvent.getTriggerTime()) < quietMs;
    }
}
