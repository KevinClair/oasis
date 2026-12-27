package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.dao.*;
import com.github.kevin.oasis.models.entity.JobLogChunk;
import com.github.kevin.oasis.models.entity.JobInfo;
import com.github.kevin.oasis.models.entity.JobSchedule;
import com.github.kevin.oasis.models.vo.schedule.DispatchQueueListRequest;
import com.github.kevin.oasis.models.vo.schedule.JobListRequest;
import com.github.kevin.oasis.models.vo.schedule.JobListResponse;
import com.github.kevin.oasis.models.vo.schedule.JobLogStreamResponse;
import com.github.kevin.oasis.models.vo.schedule.JobLogVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * 调度服务分页与列表装配单元测试。
 */
@ExtendWith(MockitoExtension.class)
class ScheduleServiceImplTest {

    @Mock
    private JobInfoDao jobInfoDao;
    @Mock
    private JobScheduleDao jobScheduleDao;
    @Mock
    private DispatchQueueDao dispatchQueueDao;
    @Mock
    private JobFireLogDao jobFireLogDao;
    @Mock
    private JobLogChunkDao jobLogChunkDao;

    private ScheduleServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ScheduleServiceImpl(
                jobInfoDao, jobScheduleDao, jobFireLogDao, null, null, null, null,
                dispatchQueueDao, null, null, null, null, null, jobLogChunkDao);
    }

    @Test
    void dispatchQueuePaginationComputesOffset() {
        when(dispatchQueueDao.selectList(any())).thenReturn(List.of());
        when(dispatchQueueDao.countList(any())).thenReturn(0L);

        DispatchQueueListRequest request = new DispatchQueueListRequest();
        request.setCurrent(3);
        request.setSize(10);
        service.getDispatchQueueList(request);

        // 回归：offset 曾被错误地放在 size>200 分支内，常规分页 OFFSET 为 NULL 直接 SQL 报错。
        assertEquals(20, request.getOffset());
    }

    @Test
    void dispatchQueueOversizedPageClampedAndOffsetConsistent() {
        when(dispatchQueueDao.selectList(any())).thenReturn(List.of());
        when(dispatchQueueDao.countList(any())).thenReturn(0L);

        DispatchQueueListRequest request = new DispatchQueueListRequest();
        request.setCurrent(3);
        request.setSize(500);
        service.getDispatchQueueList(request);

        assertEquals(200, request.getSize());
        assertEquals(400, request.getOffset());
    }

    @Test
    void jobListBatchLoadsSchedulesWithoutNPlusOne() {
        JobInfo job1 = JobInfo.builder().id(1L).appCode("app").jobName("j1").build();
        JobInfo job2 = JobInfo.builder().id(2L).appCode("app").jobName("j2").build();
        when(jobInfoDao.selectJobList(any())).thenReturn(List.of(job1, job2));
        when(jobInfoDao.countJobList(any())).thenReturn(2L);
        when(jobScheduleDao.selectByJobIds(anyList())).thenReturn(List.of(
                JobSchedule.builder().jobId(1L).nextTriggerTime(111L).build(),
                JobSchedule.builder().jobId(2L).nextTriggerTime(222L).build()));

        JobListRequest request = new JobListRequest();
        JobListResponse response = service.getJobList(request);

        assertEquals(2, response.getRecords().size());
        assertEquals(111L, response.getRecords().get(0).getNextTriggerTime());
        assertEquals(222L, response.getRecords().get(1).getNextTriggerTime());
        verify(jobScheduleDao, times(1)).selectByJobIds(anyList());
        verify(jobScheduleDao, never()).selectByJobId(anyLong());
    }

    @Test
    void logChunksPollIncrementallyBySeqNo() {
        when(jobFireLogDao.selectLogDetailById(1L)).thenReturn(JobLogVO.builder().id(1L).status("RUNNING").build());
        when(jobLogChunkDao.selectAfterSeq(1L, 0, 500)).thenReturn(List.of(
                JobLogChunk.builder().seqNo(1).logTime(10L).logContent("a").build(),
                JobLogChunk.builder().seqNo(2).logTime(20L).logContent("b").build()));

        JobLogStreamResponse response = service.getLogChunks(1L, null, null);

        assertEquals("RUNNING", response.getStatus());
        assertEquals(2, response.getLastSeqNo());
        assertEquals(2, response.getRecords().size());
        assertEquals("b", response.getRecords().get(1).getLogContent());
    }
}
