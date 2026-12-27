package com.github.kevin.oasis.services.impl;

import com.github.kevin.oasis.config.SchedulerRuntimeProperties;
import com.github.kevin.oasis.dao.DispatchQueueDao;
import com.github.kevin.oasis.dao.ExecutorNodeDao;
import com.github.kevin.oasis.dao.JobFireLogDao;
import com.github.kevin.oasis.global.metrics.SchedulerMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.github.kevin.oasis.models.entity.DispatchQueue;
import com.github.kevin.oasis.models.entity.JobFireLog;
import com.github.kevin.oasis.models.entity.JobInfo;
import com.github.kevin.oasis.services.DispatchResult;
import com.github.kevin.oasis.services.ExecutorDispatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 触发管道单元测试：失败下发入补偿队列时目标地址为空不得违反 NOT NULL 约束。
 */
@ExtendWith(MockitoExtension.class)
class JobTriggerExecutorServiceImplTest {

    @Mock
    private JobFireLogDao jobFireLogDao;
    @Mock
    private DispatchQueueDao dispatchQueueDao;
    @Mock
    private ExecutorDispatchService executorDispatchService;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private ExecutorNodeDao executorNodeDao;

    private SimpleMeterRegistry meterRegistry;
    private JobTriggerExecutorServiceImpl service;

    @BeforeEach
    void setUp() {
        ThreadPoolExecutor directExecutor = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>()) {
            @Override
            public void execute(Runnable command) {
                command.run();
            }
        };
        meterRegistry = new SimpleMeterRegistry();
        SchedulerMetrics schedulerMetrics = new SchedulerMetrics(meterRegistry, dispatchQueueDao, executorNodeDao);
        service = new JobTriggerExecutorServiceImpl(jobFireLogDao, dispatchQueueDao,
                executorDispatchService, new SchedulerRuntimeProperties(), directExecutor, transactionManager,
                schedulerMetrics);
        service.init();
        doAnswer(inv -> {
            inv.getArgument(0, JobFireLog.class).setId(100L);
            return 1;
        }).when(jobFireLogDao).insert(any());
    }

    private JobInfo job(int retryCount) {
        return JobInfo.builder().id(10L).appCode("app").status(true).retryCount(retryCount).build();
    }

    @Test
    void dispatchFailureWithoutAddressEnqueuesRetryWithEmptyTarget() {
        when(executorDispatchService.dispatch(any(), eq(100L), eq(1), any()))
                .thenReturn(DispatchResult.builder().success(false).errorMessage("无可用执行器节点").build());

        Long fireLogId = service.trigger(job(2), "SCHEDULE", null, 1);

        assertEquals(100L, fireLogId);
        ArgumentCaptor<DispatchQueue> captor = ArgumentCaptor.forClass(DispatchQueue.class);
        verify(dispatchQueueDao).insert(captor.capture());
        // 回归：target_address 列 NOT NULL，null 地址曾导致入队必失败、重试功能整体失效
        assertEquals("", captor.getValue().getTargetAddress());
        assertEquals("PENDING", captor.getValue().getStatus());
        assertEquals(1.0, meterRegistry.get(SchedulerMetrics.TRIGGER_TOTAL).tag("result", "failure").counter().count());
        assertEquals(1L, meterRegistry.get(SchedulerMetrics.TRIGGER_LATENCY).tag("result", "failure").timer().count());
    }

    @Test
    void dispatchSuccessDoesNotEnqueueRetry() {
        when(executorDispatchService.dispatch(any(), eq(100L), eq(1), any()))
                .thenReturn(DispatchResult.builder().success(true).executorAddress("1.2.3.4:19091").build());

        service.trigger(job(2), "SCHEDULE", null, 1);

        verify(dispatchQueueDao, never()).insert(any());
        assertEquals(1.0, meterRegistry.get(SchedulerMetrics.TRIGGER_TOTAL).tag("result", "success").counter().count());
        assertEquals(1L, meterRegistry.get(SchedulerMetrics.TRIGGER_LATENCY).tag("result", "success").timer().count());
    }

    @Test
    void dispatchExceptionCountsAsFailureTrigger() {
        when(executorDispatchService.dispatch(any(), eq(100L), eq(1), any()))
                .thenThrow(new IllegalStateException("executor boom"));

        assertThrows(IllegalStateException.class, () -> service.trigger(job(0), "SCHEDULE", null, 1));

        assertEquals(1.0, meterRegistry.get(SchedulerMetrics.TRIGGER_TOTAL).tag("result", "failure").counter().count());
        assertEquals(0.0, meterRegistry.get(SchedulerMetrics.TRIGGER_TOTAL).tag("result", "success").counter().count());
    }
}
