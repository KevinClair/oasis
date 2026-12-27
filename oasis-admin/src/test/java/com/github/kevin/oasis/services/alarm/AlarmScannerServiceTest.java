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

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 告警扫描器单元测试：批量预加载、静默期缓存、上限续扫。
 */
@ExtendWith(MockitoExtension.class)
class AlarmScannerServiceTest {

    @Mock
    private JobFireLogDao jobFireLogDao;
    @Mock
    private JobInfoDao jobInfoDao;
    @Mock
    private JobAlarmPolicyDao jobAlarmPolicyDao;
    @Mock
    private AppAlarmTemplateDao appAlarmTemplateDao;
    @Mock
    private JobAlarmEventDao jobAlarmEventDao;

    private SchedulerRuntimeProperties properties;
    private AlarmScannerService service;

    @BeforeEach
    void setUp() {
        properties = new SchedulerRuntimeProperties();
        service = new AlarmScannerService(properties, jobFireLogDao, jobInfoDao,
                jobAlarmPolicyDao, appAlarmTemplateDao, jobAlarmEventDao);
    }

    private JobFireLog failedLog(long id, long jobId, LocalDateTime updateTime) {
        return JobFireLog.builder().id(id).jobId(jobId).status("FAILED")
                .errorMessage("boom").updateTime(updateTime).build();
    }

    private JobInfo job(long id, String appCode) {
        return JobInfo.builder().id(id).appCode(appCode).jobName("job-" + id).handlerName("h").build();
    }

    private AppAlarmTemplate enabledTemplate(String appCode) {
        return AppAlarmTemplate.builder().appCode(appCode).enabled(true).quietPeriodMinutes(10).build();
    }

    private long lastScanTime() throws Exception {
        Field f = AlarmScannerService.class.getDeclaredField("lastScanTime");
        f.setAccessible(true);
        return f.getLong(service);
    }

    @Test
    void batchLoadsAndDedupsQuietPeriodPerJob() {
        LocalDateTime t = LocalDateTime.now().withNano(0);
        when(jobFireLogDao.selectFailedSince(anyLong(), anyInt())).thenReturn(List.of(
                failedLog(1, 10, t), failedLog(2, 10, t)));
        when(jobInfoDao.selectByIds(anyList())).thenReturn(List.of(job(10, "app")));
        when(jobAlarmPolicyDao.selectByJobIds(anyList())).thenReturn(List.of());
        when(appAlarmTemplateDao.selectByAppCodes(anyList())).thenReturn(List.of(enabledTemplate("app")));
        when(jobAlarmEventDao.selectLatestByJobId(10L)).thenReturn(null);
        when(jobAlarmEventDao.insert(any())).thenReturn(1);

        service.scanFailedJobs();

        // 同一 job 两条失败：只产生一个告警事件，静默期只查一次
        verify(jobAlarmEventDao, times(1)).insert(any());
        verify(jobAlarmEventDao, times(1)).selectLatestByJobId(10L);
        // 批量预加载：各一次，而不是逐条 N+1
        verify(jobInfoDao, times(1)).selectByIds(anyList());
        verify(jobAlarmPolicyDao, times(1)).selectByJobIds(anyList());
        verify(appAlarmTemplateDao, times(1)).selectByAppCodes(anyList());
        verify(jobInfoDao, never()).selectById(anyLong());
    }

    @Test
    void disabledPolicyWithoutTemplateSkips() {
        LocalDateTime t = LocalDateTime.now().withNano(0);
        when(jobFireLogDao.selectFailedSince(anyLong(), anyInt())).thenReturn(List.of(failedLog(1, 10, t)));
        when(jobInfoDao.selectByIds(anyList())).thenReturn(List.of(job(10, "app")));
        when(jobAlarmPolicyDao.selectByJobIds(anyList())).thenReturn(List.of(
                JobAlarmPolicy.builder().jobId(10L).enabled(false).build()));
        when(appAlarmTemplateDao.selectByAppCodes(anyList())).thenReturn(List.of());

        service.scanFailedJobs();

        verify(jobAlarmEventDao, never()).insert(any());
    }

    @Test
    void quietPeriodSuppressesAlarm() {
        LocalDateTime t = LocalDateTime.now().withNano(0);
        when(jobFireLogDao.selectFailedSince(anyLong(), anyInt())).thenReturn(List.of(failedLog(1, 10, t)));
        when(jobInfoDao.selectByIds(anyList())).thenReturn(List.of(job(10, "app")));
        when(jobAlarmPolicyDao.selectByJobIds(anyList())).thenReturn(List.of());
        when(appAlarmTemplateDao.selectByAppCodes(anyList())).thenReturn(List.of(enabledTemplate("app")));
        when(jobAlarmEventDao.selectLatestByJobId(10L)).thenReturn(
                JobAlarmEvent.builder().jobId(10L).triggerTime(System.currentTimeMillis() - 60_000).build());

        service.scanFailedJobs();

        verify(jobAlarmEventDao, never()).insert(any());
    }

    @Test
    void hitLimitContinuesFromLastUpdateTime() throws Exception {
        properties.setAlarmScanLimit(2);
        LocalDateTime t = LocalDateTime.now().minusSeconds(5).withNano(0);
        when(jobFireLogDao.selectFailedSince(anyLong(), anyInt()))
                .thenReturn(List.of(failedLog(1, 10, t), failedLog(2, 11, t)))
                .thenReturn(List.of());
        when(jobInfoDao.selectByIds(anyList())).thenReturn(List.of(job(10, "app"), job(11, "app")));
        when(jobAlarmPolicyDao.selectByJobIds(anyList())).thenReturn(List.of());
        when(appAlarmTemplateDao.selectByAppCodes(anyList())).thenReturn(List.of(enabledTemplate("app")));
        when(jobAlarmEventDao.selectLatestByJobId(anyLong())).thenReturn(null);
        when(jobAlarmEventDao.insert(any())).thenReturn(1);

        service.scanFailedJobs();

        long expected = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        assertEquals(expected, lastScanTime(), "达到上限应从最后一条 update_time 续扫");

        service.scanFailedJobs();
        ArgumentCaptor<Long> since = ArgumentCaptor.forClass(Long.class);
        verify(jobFireLogDao, times(2)).selectFailedSince(since.capture(), eq(2));
        assertEquals(expected, since.getAllValues().get(1), "下一轮扫描应从上次的边界继续");
    }

    @Test
    void belowLimitAdvancesToNow() throws Exception {
        LocalDateTime t = LocalDateTime.now().withNano(0);
        when(jobFireLogDao.selectFailedSince(anyLong(), anyInt())).thenReturn(List.of(failedLog(1, 10, t)));
        when(jobInfoDao.selectByIds(anyList())).thenReturn(List.of(job(10, "app")));
        when(jobAlarmPolicyDao.selectByJobIds(anyList())).thenReturn(List.of());
        when(appAlarmTemplateDao.selectByAppCodes(anyList())).thenReturn(List.of(enabledTemplate("app")));
        when(jobAlarmEventDao.selectLatestByJobId(10L)).thenReturn(null);
        when(jobAlarmEventDao.insert(any())).thenReturn(1);

        long before = System.currentTimeMillis();
        service.scanFailedJobs();
        assertTrue(lastScanTime() >= before);
    }

    @Test
    void alarmContentIncludesTriggerTimeAndFireLogId() {
        LocalDateTime t = LocalDateTime.now().withNano(0);
        JobFireLog fireLog = failedLog(1, 10, t);
        fireLog.setTriggerTime(1700000000000L);
        when(jobFireLogDao.selectFailedSince(anyLong(), anyInt())).thenReturn(List.of(fireLog));
        when(jobInfoDao.selectByIds(anyList())).thenReturn(List.of(job(10, "app")));
        when(jobAlarmPolicyDao.selectByJobIds(anyList())).thenReturn(List.of());
        when(appAlarmTemplateDao.selectByAppCodes(anyList())).thenReturn(List.of(enabledTemplate("app")));
        when(jobAlarmEventDao.selectLatestByJobId(10L)).thenReturn(null);
        when(jobAlarmEventDao.insert(any())).thenReturn(1);

        service.scanFailedJobs();

        ArgumentCaptor<JobAlarmEvent> captor = ArgumentCaptor.forClass(JobAlarmEvent.class);
        verify(jobAlarmEventDao).insert(captor.capture());
        String content = captor.getValue().getAlarmContent();
        assertTrue(content.contains("任务: job-10"));
        assertTrue(content.contains("执行日志ID: 1"));
        assertTrue(content.contains("触发时间: "));
        assertTrue(content.contains("失败原因: boom"));
    }
}
