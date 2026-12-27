package com.github.kevin.oasis.services.alarm;

import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.*;
import com.github.kevin.oasis.models.entity.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 告警发送单元测试：JSON 数组格式的接收人/通道必须被正确解析。
 */
@ExtendWith(MockitoExtension.class)
class AlarmNotifySenderTest {

    @Mock
    private JobAlarmEventDao jobAlarmEventDao;
    @Mock
    private JobAlarmPolicyDao jobAlarmPolicyDao;
    @Mock
    private AppAlarmTemplateDao appAlarmTemplateDao;
    @Mock
    private JobAlarmNotifyRecordDao jobAlarmNotifyRecordDao;
    @Mock
    private AlarmNotifierRegistry notifierRegistry;
    @Mock
    private JobInfoDao jobInfoDao;
    @Mock
    private AlarmNotifier consoleNotifier;

    private AlarmNotifySender sender;

    @BeforeEach
    void setUp() {
        sender = new AlarmNotifySender(new SchedulerRuntimeProperties(), jobAlarmEventDao,
                jobAlarmPolicyDao, appAlarmTemplateDao, jobAlarmNotifyRecordDao, notifierRegistry, jobInfoDao);
    }

    private JobAlarmEvent event() {
        return JobAlarmEvent.builder().id(1L).jobId(10L).alarmContent("boom").notifyStatus("PENDING").build();
    }

    private void stubClaimAndJob() {
        when(jobAlarmEventDao.selectPendingEvents()).thenReturn(List.of(event()));
        when(jobAlarmEventDao.claimPending(1L)).thenReturn(1);
        when(jobInfoDao.selectById(10L)).thenReturn(JobInfo.builder().id(10L).appCode("app").build());
        when(jobAlarmPolicyDao.selectByJobId(10L)).thenReturn(null);
    }

    @Test
    void jsonArrayChannelsAndReceiversAreParsed() {
        stubClaimAndJob();
        when(appAlarmTemplateDao.selectByAppCode("app")).thenReturn(AppAlarmTemplate.builder()
                .appCode("app").enabled(true).receivers("[\"admin\"]").channels("[\"CONSOLE\"]").build());
        when(notifierRegistry.get("CONSOLE")).thenReturn(consoleNotifier);
        when(consoleNotifier.send(anyString(), anyString(), anyString())).thenReturn(true);

        sender.sendPendingAlarms();

        // 回归：'["CONSOLE"]' 曾被按逗号切分成未知通道，导致通知 FAILED 且无发送记录
        verify(consoleNotifier).send(eq("admin"), anyString(), eq("boom"));
        ArgumentCaptor<JobAlarmNotifyRecord> captor = ArgumentCaptor.forClass(JobAlarmNotifyRecord.class);
        verify(jobAlarmNotifyRecordDao).insert(captor.capture());
        assertEquals("CONSOLE", captor.getValue().getChannel());
        assertEquals("admin", captor.getValue().getReceiver());
        assertEquals("SUCCESS", captor.getValue().getSendStatus());
        verify(jobAlarmEventDao).updateNotifyStatus(1L, "NOTIFIED");
    }

    @Test
    void legacyCommaSeparatedChannelsStillWork() {
        stubClaimAndJob();
        when(appAlarmTemplateDao.selectByAppCode("app")).thenReturn(AppAlarmTemplate.builder()
                .appCode("app").enabled(true).receivers("admin").channels("CONSOLE,UNKNOWN").build());
        when(notifierRegistry.get("CONSOLE")).thenReturn(consoleNotifier);
        when(notifierRegistry.get("UNKNOWN")).thenReturn(null);
        when(consoleNotifier.send(anyString(), anyString(), anyString())).thenReturn(true);

        sender.sendPendingAlarms();

        verify(jobAlarmNotifyRecordDao, times(1)).insert(any());
        verify(jobAlarmEventDao).updateNotifyStatus(1L, "NOTIFIED");
    }

    @Test
    void feishuChannelUsesReceiverWebhookUrl() {
        String webhook = "https://open.feishu.cn/open-apis/bot/v2/hook/test-key";
        stubClaimAndJob();
        when(appAlarmTemplateDao.selectByAppCode("app")).thenReturn(AppAlarmTemplate.builder()
                .appCode("app").enabled(true).receivers("[\"" + webhook + "\"]").channels("[\"FEISHU\"]").build());
        AlarmNotifier feishuNotifier = mock(AlarmNotifier.class);
        when(notifierRegistry.get("FEISHU")).thenReturn(feishuNotifier);
        when(feishuNotifier.send(eq(webhook), anyString(), eq("boom"))).thenReturn(true);

        sender.sendPendingAlarms();

        verify(feishuNotifier).send(eq(webhook), anyString(), eq("boom"));
        ArgumentCaptor<JobAlarmNotifyRecord> captor = ArgumentCaptor.forClass(JobAlarmNotifyRecord.class);
        verify(jobAlarmNotifyRecordDao).insert(captor.capture());
        assertEquals("FEISHU", captor.getValue().getChannel());
        assertEquals(webhook, captor.getValue().getReceiver());
        verify(jobAlarmEventDao).updateNotifyStatus(1L, "NOTIFIED");
    }

    @Test
    void feishuWebhookCanBeConfiguredInChannelsJson() {
        String webhook = "https://open.feishu.cn/open-apis/bot/v2/hook/test-key";
        stubClaimAndJob();
        when(appAlarmTemplateDao.selectByAppCode("app")).thenReturn(AppAlarmTemplate.builder()
                .appCode("app").enabled(true)
                .channels("[{\"channel\":\"FEISHU\",\"webhook\":\"" + webhook + "\"}]").build());
        AlarmNotifier feishuNotifier = mock(AlarmNotifier.class);
        when(notifierRegistry.get("FEISHU")).thenReturn(feishuNotifier);
        when(feishuNotifier.send(eq(webhook), anyString(), eq("boom"))).thenReturn(true);

        sender.sendPendingAlarms();

        verify(feishuNotifier).send(eq(webhook), anyString(), eq("boom"));
        ArgumentCaptor<JobAlarmNotifyRecord> captor = ArgumentCaptor.forClass(JobAlarmNotifyRecord.class);
        verify(jobAlarmNotifyRecordDao).insert(captor.capture());
        assertEquals(webhook, captor.getValue().getReceiver());
    }
}
