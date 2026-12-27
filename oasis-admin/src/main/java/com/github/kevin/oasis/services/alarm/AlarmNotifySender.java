package com.github.kevin.oasis.services.alarm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.JobAlarmEventDao;
import com.github.kevin.oasis.dao.JobAlarmNotifyRecordDao;
import com.github.kevin.oasis.dao.JobAlarmPolicyDao;
import com.github.kevin.oasis.dao.AppAlarmTemplateDao;
import com.github.kevin.oasis.dao.JobInfoDao;
import com.github.kevin.oasis.models.entity.AppAlarmTemplate;
import com.github.kevin.oasis.models.entity.JobAlarmEvent;
import com.github.kevin.oasis.models.entity.JobAlarmNotifyRecord;
import com.github.kevin.oasis.models.entity.JobAlarmPolicy;
import com.github.kevin.oasis.models.entity.JobInfo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 告警通知发送器：消费 PENDING 告警事件，通过注册的通知通道投递。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AlarmNotifySender {

    private final SchedulerRuntimeProperties runtimeProperties;
    private final JobAlarmEventDao jobAlarmEventDao;
    private final JobAlarmPolicyDao jobAlarmPolicyDao;
    private final AppAlarmTemplateDao appAlarmTemplateDao;
    private final JobAlarmNotifyRecordDao jobAlarmNotifyRecordDao;
    private final AlarmNotifierRegistry notifierRegistry;
    private final JobInfoDao jobInfoDao;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Scheduled(fixedDelayString = "${oasis.scheduler.runtime.alarm-notify-interval-ms:10000}")
    public void sendPendingAlarms() {
        if (!runtimeProperties.isEnabled()) {
            return;
        }

        List<JobAlarmEvent> pendingEvents = jobAlarmEventDao.selectPendingEvents();
        if (pendingEvents == null || pendingEvents.isEmpty()) {
            return;
        }

        for (JobAlarmEvent event : pendingEvents) {
            try {
                sendSingleAlarm(event);
            } catch (Exception e) {
                log.error("send alarm failed, eventId={}", event.getId(), e);
                updateEventStatus(event, "FAILED", "send error: " + e.getMessage());
            }
        }
    }

    private void sendSingleAlarm(JobAlarmEvent event) {
        // CAS 抢占：多 admin 节点部署时，同一事件只会被一个节点投递。
        if (jobAlarmEventDao.claimPending(event.getId()) <= 0) {
            return;
        }

        JobInfo jobInfo = jobInfoDao.selectById(event.getJobId());
        String appCode = jobInfo == null ? null : jobInfo.getAppCode();

        // 获取告警策略以确定接收人和通道
        JobAlarmPolicy policy = jobAlarmPolicyDao.selectByJobId(event.getJobId());
        AppAlarmTemplate template = appCode == null ? null : appAlarmTemplateDao.selectByAppCode(appCode);

        // 确定接收人和通道（策略优先，模板兜底）
        String receivers = null;
        String channels = null;
        if (policy != null && Boolean.TRUE.equals(policy.getEnabled())) {
            receivers = policy.getReceivers();
            channels = policy.getChannels();
            if (Boolean.TRUE.equals(policy.getInheritAppTemplate()) && template != null) {
                if (receivers == null) receivers = template.getReceivers();
                if (channels == null) channels = template.getChannels();
            }
        } else if (template != null && Boolean.TRUE.equals(template.getEnabled())) {
            receivers = template.getReceivers();
            channels = template.getChannels();
        }

        // receivers/channels 以 JSON 数组存储（如 '["CONSOLE"]'），不能直接按逗号切分
        List<String> channelList = parseList(channels);
        if (channelList.isEmpty()) {
            channelList = List.of("CONSOLE"); // 默认控制台输出
        }
        List<String> receiverList = parseList(receivers);
        String receiverText = receiverList.isEmpty() ? "admin" : String.join(",", receiverList);

        boolean anySuccess = false;
        StringBuilder response = new StringBuilder();

        String title = "任务执行失败告警";
        String content = event.getAlarmContent();

        for (String ch : channelList) {
            AlarmNotifier notifier = notifierRegistry.get(ch);
            if (notifier == null) {
                response.append(ch).append(":未知通道; ");
                continue;
            }

            String channelReceiver = resolveChannelReceiver(channels, ch, receiverText);
            boolean ok = notifier.send(channelReceiver, title, content);
            if (ok) {
                anySuccess = true;
                response.append(ch).append(":OK; ");
            } else {
                response.append(ch).append(":FAIL; ");
            }

            // 记录每次发送结果
            jobAlarmNotifyRecordDao.insert(JobAlarmNotifyRecord.builder()
                    .alarmEventId(event.getId())
                    .channel(ch)
                    .receiver(channelReceiver)
                    .sendStatus(ok ? "SUCCESS" : "FAILED")
                    .responseMessage(ok ? "OK" : "send failed")
                    .sendTime(System.currentTimeMillis())
                    .build());
        }

        // 更新告警事件通知状态
        String finalStatus = anySuccess ? "NOTIFIED" : "FAILED";
        updateEventStatus(event, finalStatus, response.toString());
    }

    /**
     * 兼容 JSON 数组与历史逗号分隔两种存储格式。
     */
    private List<String> parseList(String value) {
        if (value == null || value.isBlank()) {
            return new ArrayList<>();
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("[")) {
            try {
                JsonNode array = objectMapper.readTree(trimmed);
                List<String> result = new ArrayList<>();
                if (array.isArray()) {
                    for (JsonNode item : array) {
                        String text = null;
                        if (item.isTextual()) {
                            text = item.asText();
                        } else if (item.isObject()) {
                            text = item.hasNonNull("channel") ? item.get("channel").asText()
                                    : item.path("name").asText(null);
                        }
                        if (text != null && !text.isBlank()) {
                            result.add(text.trim());
                        }
                    }
                }
                return result;
            } catch (Exception e) {
                log.warn("告警接收人/通道 JSON 解析失败，回退逗号切分, value={}", value);
            }
        }
        List<String> result = new ArrayList<>();
        for (String item : trimmed.split(",")) {
            if (!item.isBlank()) {
                result.add(item.trim());
            }
        }
        return result;
    }

    /**
     * 支持在 channels JSON 中直接配置通道接收地址，例如：
     * [{"channel":"FEISHU","webhook":"https://open.feishu.cn/open-apis/bot/v2/hook/xxx"}]。
     * 未配置时回退到 receivers 解析结果。
     */
    private String resolveChannelReceiver(String channels, String channel, String defaultReceiver) {
        if (channels == null || !channels.trim().startsWith("[")) {
            return defaultReceiver;
        }
        try {
            JsonNode array = objectMapper.readTree(channels.trim());
            if (!array.isArray()) {
                return defaultReceiver;
            }
            for (JsonNode item : array) {
                if (!item.isObject()) {
                    continue;
                }
                String name = item.hasNonNull("channel") ? item.get("channel").asText()
                        : item.path("name").asText("");
                if (!channel.equalsIgnoreCase(name)) {
                    continue;
                }
                String webhook = item.hasNonNull("webhook") ? item.get("webhook").asText()
                        : item.path("url").asText(null);
                if (webhook != null && !webhook.isBlank()) {
                    return webhook.trim();
                }
            }
        } catch (Exception e) {
            log.warn("告警通道接收地址解析失败，回退 receivers, channels={}", channels);
        }
        return defaultReceiver;
    }

    private void updateEventStatus(JobAlarmEvent event, String status, String responseMessage) {
        jobAlarmEventDao.updateNotifyStatus(event.getId(), status);
        log.info("alarm event {} status updated to {}, response: {}", event.getId(), status, responseMessage);
    }
}
