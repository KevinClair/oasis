package com.github.kevin.oasis.services.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.DispatchQueueDao;
import com.github.kevin.oasis.dao.JobFireLogDao;
import com.github.kevin.oasis.dao.JobInfoDao;
import com.github.kevin.oasis.models.entity.DispatchQueue;
import com.github.kevin.oasis.models.entity.JobFireLog;
import com.github.kevin.oasis.models.entity.JobInfo;
import com.github.kevin.oasis.models.vo.schedule.DispatchRetryPayload;
import com.github.kevin.oasis.services.DispatchResult;
import com.github.kevin.oasis.services.ExecutorDispatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * dispatch_queue 重试处理器单元测试。
 * 使用 CallerRuns + SynchronousQueue 让重试任务在调用线程内同步执行，便于断言。
 */
@ExtendWith(MockitoExtension.class)
class DispatchRetryServiceTest {

    @Mock
    private DispatchQueueDao dispatchQueueDao;
    @Mock
    private JobInfoDao jobInfoDao;
    @Mock
    private JobFireLogDao jobFireLogDao;
    @Mock
    private ExecutorDispatchService executorDispatchService;

    private SchedulerRuntimeProperties properties;
    private DispatchRetryService service;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        properties = new SchedulerRuntimeProperties();
        // 覆写 execute 让任务在调用线程内同步执行，保证断言无竞态。
        ThreadPoolExecutor directExecutor = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>()) {
            @Override
            public void execute(Runnable command) {
                command.run();
            }
        };
        service = new DispatchRetryService(properties, dispatchQueueDao, jobInfoDao, jobFireLogDao,
                executorDispatchService, directExecutor);
    }

    private DispatchQueue queue(long id, long fireLogId, long jobId, int retryCount, String payload) {
        return DispatchQueue.builder()
                .id(id).fireLogId(fireLogId).jobId(jobId)
                .retryCount(retryCount).status("PENDING").payload(payload)
                .build();
    }

    private String payload(int maxRetry) throws Exception {
        return objectMapper.writeValueAsString(
                DispatchRetryPayload.builder().triggerParam("p").maxRetry(maxRetry).build());
    }

    private JobInfo jobInfo(long id) {
        return JobInfo.builder().id(id).appCode("app").status(true).retryCount(3).build();
    }

    private void stubSingleDue(DispatchQueue q, JobInfo info) {
        when(dispatchQueueDao.selectDueRecords(anyLong(), anyInt())).thenReturn(List.of(q));
        when(jobInfoDao.selectByIds(anyList())).thenReturn(info == null ? List.of() : List.of(info));
        when(dispatchQueueDao.claimProcessing(q.getId())).thenReturn(1);
    }

    @Test
    void payloadRoundTripWorks() throws Exception {
        // 回归：@Builder 抑制默认构造器曾导致 Jackson 无法反序列化，重试全量失败。
        DispatchRetryPayload parsed = objectMapper.readValue(payload(3), DispatchRetryPayload.class);
        assertEquals(3, parsed.getMaxRetry());
        assertEquals("p", parsed.getTriggerParam());
    }

    @Test
    void retrySuccessMarksQueueSuccessAndLogRunning() throws Exception {
        DispatchQueue q = queue(1, 100, 10, 0, payload(3));
        stubSingleDue(q, jobInfo(10));
        when(jobFireLogDao.selectById(100L)).thenReturn(JobFireLog.builder().id(100L).status("PENDING").attemptNo(1).build());
        when(executorDispatchService.dispatch(any(), eq(100L), eq(2), eq("p")))
                .thenReturn(DispatchResult.builder().success(true).executorAddress("1.2.3.4:19091").build());

        service.retryDispatchQueue();

        verify(dispatchQueueDao).markSuccess(1L);
        ArgumentCaptor<JobFireLog> captor = ArgumentCaptor.forClass(JobFireLog.class);
        verify(jobFireLogDao).updateDispatch(captor.capture());
        assertEquals("RUNNING", captor.getValue().getStatus());
        assertEquals(2, captor.getValue().getAttemptNo());
    }

    @Test
    void alreadySuccessFireLogSkipsDispatch() throws Exception {
        DispatchQueue q = queue(1, 100, 10, 0, payload(3));
        stubSingleDue(q, jobInfo(10));
        when(jobFireLogDao.selectById(100L)).thenReturn(JobFireLog.builder().id(100L).status("SUCCESS").attemptNo(1).build());

        service.retryDispatchQueue();

        verify(dispatchQueueDao).markSuccess(1L);
        verify(executorDispatchService, never()).dispatch(any(), any(), any(), any());
    }

    @Test
    void cancelledFireLogMarksDeadWithoutDispatch() throws Exception {
        DispatchQueue q = queue(1, 100, 10, 0, payload(3));
        stubSingleDue(q, jobInfo(10));
        when(jobFireLogDao.selectById(100L)).thenReturn(JobFireLog.builder().id(100L).status("CANCELLED").attemptNo(1).build());

        service.retryDispatchQueue();

        verify(dispatchQueueDao).markDead(eq(1L), anyString());
        verify(executorDispatchService, never()).dispatch(any(), any(), any(), any());
    }

    @Test
    void corruptedPayloadMarksDeadInsteadOfLooping() throws Exception {
        DispatchQueue q = queue(1, 100, 10, 0, "{corrupted-json");
        stubSingleDue(q, jobInfo(10));

        service.retryDispatchQueue();

        verify(dispatchQueueDao).markDead(eq(1L), anyString());
        ArgumentCaptor<JobFireLog> captor = ArgumentCaptor.forClass(JobFireLog.class);
        verify(jobFireLogDao).updateDispatch(captor.capture());
        assertEquals("FAILED", captor.getValue().getStatus());
        verify(executorDispatchService, never()).dispatch(any(), any(), any(), any());
    }

    @Test
    void failWithRetriesLeftReschedulesWithBackoff() throws Exception {
        DispatchQueue q = queue(1, 100, 10, 0, payload(3));
        stubSingleDue(q, jobInfo(10));
        when(jobFireLogDao.selectById(100L)).thenReturn(JobFireLog.builder().id(100L).status("PENDING").attemptNo(1).build());
        when(executorDispatchService.dispatch(any(), eq(100L), eq(2), any()))
                .thenReturn(DispatchResult.builder().success(false).errorMessage("conn refused").build());

        long before = System.currentTimeMillis();
        service.retryDispatchQueue();

        ArgumentCaptor<Long> nextRetry = ArgumentCaptor.forClass(Long.class);
        verify(dispatchQueueDao).reschedule(eq(1L), eq(1), nextRetry.capture(), anyString());
        assertTrue(nextRetry.getValue() >= before + properties.getDispatchRetryBackoffMs());
        verify(dispatchQueueDao, never()).markDead(anyLong(), anyString());
    }

    @Test
    void exhaustedRetriesMarksDeadAndFailed() throws Exception {
        DispatchQueue q = queue(1, 100, 10, 2, payload(3));
        stubSingleDue(q, jobInfo(10));
        when(jobFireLogDao.selectById(100L)).thenReturn(JobFireLog.builder().id(100L).status("PENDING").attemptNo(3).build());
        when(executorDispatchService.dispatch(any(), eq(100L), eq(4), any()))
                .thenReturn(DispatchResult.builder().success(false).errorMessage("still down").build());

        service.retryDispatchQueue();

        verify(dispatchQueueDao).markDead(eq(1L), anyString());
        ArgumentCaptor<JobFireLog> captor = ArgumentCaptor.forClass(JobFireLog.class);
        verify(jobFireLogDao).updateDispatch(captor.capture());
        assertEquals("FAILED", captor.getValue().getStatus());
    }

    @Test
    void missingJobMarksDead() throws Exception {
        DispatchQueue q = queue(1, 100, 10, 0, payload(3));
        stubSingleDue(q, null);

        service.retryDispatchQueue();

        verify(dispatchQueueDao).markDead(eq(1L), anyString());
        verify(executorDispatchService, never()).dispatch(any(), any(), any(), any());
    }

    @Test
    void claimFailureSkipsRecord() throws Exception {
        DispatchQueue q = queue(1, 100, 10, 0, payload(3));
        when(dispatchQueueDao.selectDueRecords(anyLong(), anyInt())).thenReturn(List.of(q));
        when(jobInfoDao.selectByIds(anyList())).thenReturn(List.of(jobInfo(10)));
        when(dispatchQueueDao.claimProcessing(1L)).thenReturn(0);

        service.retryDispatchQueue();

        verify(executorDispatchService, never()).dispatch(any(), any(), any(), any());
        verify(dispatchQueueDao, never()).markSuccess(anyLong());
    }
}
