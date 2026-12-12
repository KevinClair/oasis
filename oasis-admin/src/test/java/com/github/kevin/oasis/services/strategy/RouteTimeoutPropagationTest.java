package com.github.kevin.oasis.services.strategy;

import com.github.kevin.oasis.models.entity.Application;
import com.github.kevin.oasis.models.entity.ExecutorNode;
import com.github.kevin.oasis.services.DispatchResult;
import com.github.kevin.oasis.services.ExecutorInvokeClient;
import com.github.kevin.oasis.services.strategy.route.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 回归：任务超时时间必须随下发请求传到执行器（历史缺陷：链路丢失 timeoutSeconds，
 * 执行器永远按默认 30s 处理，短超时任务不会被中断）。
 */
@ExtendWith(MockitoExtension.class)
class RouteTimeoutPropagationTest {

    @Mock
    private ExecutorInvokeClient invokeClient;

    private RouteDispatchContext context() {
        return RouteDispatchContext.builder()
                .jobId(1L)
                .app(Application.builder().appCode("app").appKey("key").build())
                .nodes(List.of(ExecutorNode.builder().address("1.2.3.4:19091").build()))
                .fireLogId(100L)
                .attemptNo(1)
                .handlerName("h")
                .triggerParam("p")
                .timeoutSeconds(7)
                .build();
    }

    private void stubSuccess() {
        when(invokeClient.invoke(anyString(), any(), anyLong(), anyInt(), anyString(), any(), anyInt()))
                .thenReturn(DispatchResult.builder().success(true).executorAddress("1.2.3.4:19091").build());
    }

    @Test
    void roundPropagatesTimeout() {
        stubSuccess();
        new RoundRouteDispatchStrategy(invokeClient).dispatch(context());
        verify(invokeClient).invoke(eq("1.2.3.4:19091"), any(), eq(100L), eq(1), eq("h"), eq("p"), eq(7));
    }

    @Test
    void randomPropagatesTimeout() {
        stubSuccess();
        new RandomRouteDispatchStrategy(invokeClient).dispatch(context());
        verify(invokeClient).invoke(anyString(), any(), eq(100L), eq(1), eq("h"), eq("p"), eq(7));
    }

    @Test
    void failoverPropagatesTimeout() {
        stubSuccess();
        new FailoverRouteDispatchStrategy(invokeClient).dispatch(context());
        verify(invokeClient).invoke(anyString(), any(), eq(100L), eq(1), eq("h"), eq("p"), eq(7));
    }

    @Test
    void broadcastPropagatesTimeout() {
        stubSuccess();
        ThreadPoolExecutor direct = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>()) {
            @Override
            public void execute(Runnable command) {
                command.run();
            }
        };
        new BroadcastRouteDispatchStrategy(invokeClient, direct).dispatch(context());
        verify(invokeClient).invoke(anyString(), any(), eq(100L), eq(1), eq("h"), eq("p"), eq(7));
    }
}
