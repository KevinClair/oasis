package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.DispatchQueueDao;
import com.github.kevin.oasis.dao.ExecutorNodeDao;
import com.github.kevin.oasis.dao.JobFireLogDao;
import com.github.kevin.oasis.dao.JobLogChunkDao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DataRetentionServiceTest {

    @Mock
    private JobFireLogDao jobFireLogDao;
    @Mock
    private JobLogChunkDao jobLogChunkDao;
    @Mock
    private DispatchQueueDao dispatchQueueDao;
    @Mock
    private ExecutorNodeDao executorNodeDao;

    private SchedulerRuntimeProperties properties;
    private DataRetentionService service;

    @BeforeEach
    void setUp() {
        properties = new SchedulerRuntimeProperties();
        properties.setRetentionDays(30);
        properties.setRetentionCleanupBatchSize(500);
        properties.setRetentionCleanupMaxBatches(100);
        properties.setOfflineNodeRetentionDays(7);
        service = new DataRetentionService(
                properties, jobFireLogDao, jobLogChunkDao, dispatchQueueDao, executorNodeDao);
    }

    @Test
    void cleanupDeletesInBatchesUntilExhausted() {
        when(jobLogChunkDao.deleteBefore(any(), anyInt())).thenReturn(500, 500, 120);
        when(jobFireLogDao.deleteTerminalBefore(any(), anyInt())).thenReturn(0);
        when(dispatchQueueDao.deleteTerminalBefore(any(), anyInt())).thenReturn(0);
        when(executorNodeDao.deleteOfflineBefore(any(), anyInt())).thenReturn(0);

        service.cleanupExpiredData();

        verify(jobLogChunkDao, times(3)).deleteBefore(any(), eq(500));
        verify(jobFireLogDao, times(1)).deleteTerminalBefore(any(), eq(500));
        verify(dispatchQueueDao, times(1)).deleteTerminalBefore(any(), eq(500));
        verify(executorNodeDao, times(1)).deleteOfflineBefore(any(), eq(500));
    }

    @Test
    void cleanupStopsAtMaxBatchesPerTable() {
        properties.setRetentionCleanupMaxBatches(2);
        when(jobLogChunkDao.deleteBefore(any(), anyInt())).thenReturn(500);
        when(jobFireLogDao.deleteTerminalBefore(any(), anyInt())).thenReturn(0);
        when(dispatchQueueDao.deleteTerminalBefore(any(), anyInt())).thenReturn(0);
        when(executorNodeDao.deleteOfflineBefore(any(), anyInt())).thenReturn(0);

        service.cleanupExpiredData();

        verify(jobLogChunkDao, times(2)).deleteBefore(any(), eq(500));
    }

    @Test
    void cleanupSkippedWhenRetentionDisabled() {
        properties.setRetentionDays(0);

        service.cleanupExpiredData();

        verify(jobLogChunkDao, never()).deleteBefore(any(), anyInt());
        verify(jobFireLogDao, never()).deleteTerminalBefore(any(), anyInt());
        verify(dispatchQueueDao, never()).deleteTerminalBefore(any(), anyInt());
        verify(executorNodeDao, never()).deleteOfflineBefore(any(), anyInt());
    }
}
