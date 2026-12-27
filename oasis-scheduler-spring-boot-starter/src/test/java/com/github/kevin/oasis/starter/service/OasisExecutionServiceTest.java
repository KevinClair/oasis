package com.github.kevin.oasis.starter.service;

import com.github.kevin.oasis.starter.autoconfigure.OasisSchedulerProperties;
import com.github.kevin.oasis.starter.client.OasisAdminClient;
import com.github.kevin.oasis.starter.handler.OasisJobHandler;
import com.github.kevin.oasis.starter.model.ExecutorCallbackResultRequest;
import com.github.kevin.oasis.starter.model.ExecutorInvokeRequest;
import com.github.kevin.oasis.starter.model.ExecutorLogStreamRequest;
import com.github.kevin.oasis.starter.model.OasisJobResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 执行服务单元测试：成功/失败/超时/队列满回调与结果回调有界重试。
 */
@ExtendWith(MockitoExtension.class)
class OasisExecutionServiceTest {

    @Mock
    private JobHandlerRegistry handlerRegistry;
    @Mock
    private OasisAdminClient adminClient;

    private OasisSchedulerProperties properties;
    private OasisExecutionService service;

    @BeforeAll
    static void warmUpLocalAddress() throws Exception {
        // 某些环境下首次 getLocalHost 会触发数秒的 DNS/mDNS 超时，预热一次避免回调线程被拖慢。
        java.net.InetAddress.getLocalHost();
    }

    @BeforeEach
    void setUp() {
        properties = new OasisSchedulerProperties();
        properties.setAppCode("app");
        properties.setAppKey("key");
        properties.getWorker().setCoreSize(1);
        properties.getWorker().setMaxSize(1);
        properties.getWorker().setQueueCapacity(1);
        properties.getCallback().setResultMaxAttempts(3);
        properties.getCallback().setResultRetryBackoffMs(1);
        properties.getShutdown().setAwaitTerminationSeconds(0);
        service = new OasisExecutionService(handlerRegistry, adminClient, properties);
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    private ExecutorInvokeRequest invoke(long fireLogId, Integer timeoutSeconds) {
        ExecutorInvokeRequest req = new ExecutorInvokeRequest();
        req.setFireLogId(fireLogId);
        req.setAttemptNo(1);
        req.setHandlerName("h");
        req.setTimeoutSeconds(timeoutSeconds);
        return req;
    }

    private void stubHandler(OasisJobHandler handler) {
        when(handlerRegistry.get("h")).thenReturn(Optional.of(handler));
    }

    @FunctionalInterface
    private interface HandlerFn {
        OasisJobResult apply(com.github.kevin.oasis.starter.context.OasisJobContext context) throws Exception;
    }

    private OasisJobHandler handler(HandlerFn fn) {
        return new OasisJobHandler() {
            @Override
            public String handlerName() {
                return "h";
            }

            @Override
            public OasisJobResult execute(com.github.kevin.oasis.starter.context.OasisJobContext context) throws Exception {
                return fn.apply(context);
            }
        };
    }

    @Test
    void successHandlerCallbacksSuccess() {
        stubHandler(handler(ctx -> OasisJobResult.success()));
        when(adminClient.callbackResult(any())).thenReturn(true);

        assertTrue(service.submit(invoke(1L, 30)));

        ArgumentCaptor<ExecutorCallbackResultRequest> captor = ArgumentCaptor.forClass(ExecutorCallbackResultRequest.class);
        verify(adminClient, timeout(5000)).callbackResult(captor.capture());
        assertEquals("SUCCESS", captor.getValue().getStatus());
        assertEquals(1L, captor.getValue().getFireLogId());
    }

    @Test
    void failingHandlerCallbacksFailed() {
        stubHandler(handler(ctx -> OasisJobResult.fail("biz error")));
        when(adminClient.callbackResult(any())).thenReturn(true);

        service.submit(invoke(2L, 30));

        ArgumentCaptor<ExecutorCallbackResultRequest> captor = ArgumentCaptor.forClass(ExecutorCallbackResultRequest.class);
        verify(adminClient, timeout(5000)).callbackResult(captor.capture());
        assertEquals("FAILED", captor.getValue().getStatus());
        assertEquals("biz error", captor.getValue().getErrorMessage());
    }

    @Test
    void throwingHandlerCallbacksFailed() {
        stubHandler(handler(ctx -> {
            throw new IllegalStateException("boom");
        }));
        when(adminClient.callbackResult(any())).thenReturn(true);

        service.submit(invoke(3L, 30));

        ArgumentCaptor<ExecutorCallbackResultRequest> captor = ArgumentCaptor.forClass(ExecutorCallbackResultRequest.class);
        verify(adminClient, timeout(5000)).callbackResult(captor.capture());
        assertEquals("FAILED", captor.getValue().getStatus());
    }

    @Test
    void missingHandlerCallbacksFailed() {
        when(handlerRegistry.get("h")).thenReturn(Optional.empty());
        when(adminClient.callbackResult(any())).thenReturn(true);

        service.submit(invoke(4L, 30));

        ArgumentCaptor<ExecutorCallbackResultRequest> captor = ArgumentCaptor.forClass(ExecutorCallbackResultRequest.class);
        verify(adminClient, timeout(5000)).callbackResult(captor.capture());
        assertEquals("FAILED", captor.getValue().getStatus());
    }

    @Test
    void timeoutInterruptsHandlerAndCallbacksTimeout() {
        stubHandler(handler(ctx -> {
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
            }
            return OasisJobResult.success();
        }));
        when(adminClient.callbackResult(any())).thenReturn(true);

        service.submit(invoke(5L, 1));

        ArgumentCaptor<ExecutorCallbackResultRequest> captor = ArgumentCaptor.forClass(ExecutorCallbackResultRequest.class);
        verify(adminClient, timeout(6000)).callbackResult(captor.capture());
        assertEquals("TIMEOUT", captor.getValue().getStatus());
    }

    @Test
    void fullQueueRejectsWithFailedCallback() throws Exception {
        CountDownLatch block = new CountDownLatch(1);
        stubHandler(handler(ctx -> {
            block.await(10, TimeUnit.SECONDS);
            return OasisJobResult.success();
        }));
        when(adminClient.callbackResult(any())).thenReturn(true);

        try {
            assertTrue(service.submit(invoke(10L, 30)));   // 占用唯一 worker
            assertTrue(service.submit(invoke(11L, 30)));   // 占满队列
            assertFalse(service.submit(invoke(12L, 30)));  // 拒绝

            ArgumentCaptor<ExecutorCallbackResultRequest> captor = ArgumentCaptor.forClass(ExecutorCallbackResultRequest.class);
            verify(adminClient, timeout(5000).atLeastOnce()).callbackResult(captor.capture());
            assertTrue(captor.getAllValues().stream().anyMatch(r ->
                    r.getFireLogId() == 12L && "FAILED".equals(r.getStatus())));
        } finally {
            block.countDown();
        }
    }

    @Test
    void callbackRetriesUntilDelivered() {
        stubHandler(handler(ctx -> OasisJobResult.success()));
        when(adminClient.callbackResult(any())).thenReturn(false, false, true);

        service.submit(invoke(6L, 30));

        verify(adminClient, timeout(5000).times(3)).callbackResult(any());
    }

    @Test
    void callbackStopsAfterMaxAttempts() {
        stubHandler(handler(ctx -> OasisJobResult.success()));
        when(adminClient.callbackResult(any())).thenReturn(false);

        service.submit(invoke(7L, 30));

        verify(adminClient, timeout(5000).times(3)).callbackResult(any());
        // 重试耗尽后不再继续投递
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        verify(adminClient, times(3)).callbackResult(any());
    }

    @Test
    void streamsLogsIncrementallyAndFlushesOnCompletion() {
        properties.getRuntime().setExecutorLogFlushBatch(2);
        properties.getRuntime().setExecutorLogFlushIntervalMs(60_000);
        stubHandler(handler(ctx -> {
            ctx.log("a");
            ctx.log("b");
            ctx.log("c");
            return OasisJobResult.success();
        }));
        when(adminClient.logStream(any())).thenReturn(true);
        when(adminClient.callbackResult(any())).thenReturn(true);

        service.submit(invoke(20L, 30));

        ArgumentCaptor<ExecutorLogStreamRequest> captor = ArgumentCaptor.forClass(ExecutorLogStreamRequest.class);
        verify(adminClient, timeout(5000).atLeastOnce()).logStream(captor.capture());
        assertTrue(captor.getAllValues().stream().anyMatch(r ->
                r.getFireLogId() == 20L && r.getSeqNoStart() == 1 && r.getSeqNoEnd() == 2));
        assertTrue(captor.getAllValues().stream().anyMatch(r ->
                r.getFireLogId() == 20L && r.getSeqNoStart() == 3 && r.getSeqNoEnd() == 3));
        verify(adminClient, timeout(5000)).callbackResult(any());
    }
}
