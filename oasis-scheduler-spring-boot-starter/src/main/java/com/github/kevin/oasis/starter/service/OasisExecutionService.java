package com.github.kevin.oasis.starter.service;

import com.github.kevin.oasis.starter.autoconfigure.OasisSchedulerProperties;
import com.github.kevin.oasis.starter.client.OasisAdminClient;
import com.github.kevin.oasis.starter.context.LogRingBuffer;
import com.github.kevin.oasis.starter.context.OasisJobContext;
import com.github.kevin.oasis.starter.handler.OasisJobHandler;
import com.github.kevin.oasis.starter.model.*;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 执行调用请求的线程池服务，支持超时中断和异步回调。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OasisExecutionService {

    private final JobHandlerRegistry handlerRegistry;
    private final OasisAdminClient oasisAdminClient;
    private final OasisSchedulerProperties properties;

    private ExecutorService worker;

    /** 回调专用线程池，避免工作线程被 HTTP 回调阻塞 */
    private final ExecutorService callbackPool = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "oasis-callback");
        t.setDaemon(true);
        return t;
    });

    /**
     * 超时守护线程池：到点向正在执行 handler 的工作线程发送中断信号，
     * 避免在 worker 池内嵌套提交等待导致自我死锁。
     */
    private final ScheduledExecutorService timeoutScheduler = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "oasis-timeout");
        t.setDaemon(true);
        return t;
    });

    /** 日志增量刷新调度器：到点触发异步 flush，不阻塞 worker。 */
    private final ScheduledExecutorService logFlushScheduler = Executors.newScheduledThreadPool(1, r -> {
        Thread t = new Thread(r, "oasis-log-flush");
        t.setDaemon(true);
        return t;
    });

    private synchronized ExecutorService worker() {
        if (worker == null) {
            worker = new ThreadPoolExecutor(
                    properties.getWorker().getCoreSize(),
                    properties.getWorker().getMaxSize(),
                    60L,
                    TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>(properties.getWorker().getQueueCapacity()),
                    r -> {
                        Thread t = new Thread(r);
                        t.setName("oasis-worker-" + t.getId());
                        return t;
                    }
            );
        }
        return worker;
    }

    public boolean submit(ExecutorInvokeRequest request) {
        try {
            worker().submit(() -> execute(request));
            return true;
        } catch (RejectedExecutionException e) {
            // 队列已满：明确回执失败，避免执行日志永久停留在 RUNNING 状态。
            log.warn("worker queue full, reject invoke, fireLogId={}", request.getFireLogId());
            doCallback(request, new OasisJobContext(
                    request.getFireLogId(), request.getAttemptNo(), request.getTriggerParam(),
                    properties.getRuntime().getExecutorLogBufferSize()),
                    "FAILED", "执行器任务队列已满");
            return false;
        } catch (Exception e) {
            log.error("submit invoke task failed, fireLogId={}", request.getFireLogId(), e);
            return false;
        }
    }

    private void execute(ExecutorInvokeRequest request) {
        String status = "SUCCESS";
        String errMsg = null;

        OasisJobContext context = new OasisJobContext(
                request.getFireLogId(), request.getAttemptNo(), request.getTriggerParam(),
                properties.getRuntime().getExecutorLogBufferSize());
        LogStreamSession logStream = new LogStreamSession(request, context);
        context.setLogListener(logStream::onLog);
        logStream.start();

        OasisJobHandler handler;
        try {
            handler = handlerRegistry.get(request.getHandlerName())
                    .orElseThrow(() -> new IllegalStateException("handler not found: " + request.getHandlerName()));
        } catch (Exception e) {
            status = "FAILED";
            errMsg = e.getMessage();
            log.error("handler lookup failed, fireLogId={}", request.getFireLogId(), e);
            logStream.stop();
            doCallback(request, context, status, errMsg, logStream);
            return;
        }

        int timeoutSec = request.getTimeoutSeconds() != null && request.getTimeoutSeconds() > 0
                ? request.getTimeoutSeconds() : 30;

        // 当前 worker 线程直接执行 handler，由 timeoutScheduler 到点发中断，
        // 不再向同一线程池嵌套提交并阻塞等待（原实现会在满载时自我死锁）。
        long startMs = System.currentTimeMillis();
        Thread currentThread = Thread.currentThread();
        ScheduledFuture<?> timeoutGuard = timeoutScheduler.schedule(currentThread::interrupt, timeoutSec, TimeUnit.SECONDS);
        OasisJobResult result;
        try {
            result = handler.execute(context);
        } catch (InterruptedException e) {
            result = OasisJobResult.builder().success(false).retryable(false).message("执行超时被中断").build();
        } catch (Exception e) {
            result = OasisJobResult.builder().success(false).retryable(false).message(e.getMessage()).build();
        } finally {
            timeoutGuard.cancel(false);
            logStream.stop();
        }

        boolean interrupted = Thread.interrupted();
        boolean exceeded = System.currentTimeMillis() - startMs > timeoutSec * 1000L;
        if (interrupted || exceeded) {
            status = "TIMEOUT";
            errMsg = "执行超时，超过 " + timeoutSec + " 秒";
            log.warn("handler execution timed out, fireLogId={}, timeout={}s", request.getFireLogId(), timeoutSec);
        } else if (!result.isSuccess()) {
            status = "FAILED";
            errMsg = result.getMessage();
        }

        doCallback(request, context, status, errMsg, logStream);
    }

    /** 异步回调：HTTP 调用在 callbackPool 中执行，不阻塞工作线程 */
    private void doCallback(ExecutorInvokeRequest request, OasisJobContext context, String status, String errMsg) {
        doCallback(request, context, status, errMsg, null);
    }

    private void doCallback(ExecutorInvokeRequest request, OasisJobContext context, String status, String errMsg,
                            LogStreamSession logStream) {
        callbackPool.execute(() -> {
            try {
                if (logStream != null) {
                    logStream.flush();
                }
            } catch (Exception e) {
                // 日志上传失败不阻断结果回调，失败日志直接丢弃并记录。
                log.error("callback logs failed, fireLogId={}", request.getFireLogId(), e);
            }

            ExecutorCallbackResultRequest resultRequest = ExecutorCallbackResultRequest.builder()
                    .fireLogId(request.getFireLogId())
                    .attemptNo(request.getAttemptNo())
                    .status(status)
                    .errorMessage(errMsg)
                    .executorAddress(localAddress())
                    .finishTime(System.currentTimeMillis())
                    .build();
            // 有界重试：admin 短暂不可用/网络抖动时避免结果丢失（被看门狗误判 TIMEOUT）。
            // admin 侧回调幂等，重复投递安全。
            int maxAttempts = Math.max(1, properties.getCallback().getResultMaxAttempts());
            long backoffMs = Math.max(0L, properties.getCallback().getResultRetryBackoffMs());
            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                boolean delivered = false;
                try {
                    delivered = oasisAdminClient.callbackResult(resultRequest);
                } catch (Exception e) {
                    log.error("callback failed, fireLogId={}, attempt={}", request.getFireLogId(), attempt, e);
                }
                if (delivered) {
                    return;
                }
                if (attempt < maxAttempts) {
                    try {
                        Thread.sleep(backoffMs * attempt);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
            log.error("callback result exhausted all {} attempts, fireLogId={}", maxAttempts, request.getFireLogId());
        });
    }

    /** 单次执行的日志流会话：定时/攒批触发增量上报，结束时兜底 flush。 */
    private final class LogStreamSession {
        private final ExecutorInvokeRequest request;
        private final OasisJobContext context;
        private final AtomicBoolean flushing = new AtomicBoolean(false);
        private volatile ScheduledFuture<?> flushFuture;

        private LogStreamSession(ExecutorInvokeRequest request, OasisJobContext context) {
            this.request = request;
            this.context = context;
        }

        private void start() {
            long interval = Math.max(100L, properties.getRuntime().getExecutorLogFlushIntervalMs());
            flushFuture = logFlushScheduler.scheduleAtFixedRate(this::submitFlush, interval, interval, TimeUnit.MILLISECONDS);
        }

        private void stop() {
            ScheduledFuture<?> future = flushFuture;
            if (future != null) {
                future.cancel(false);
            }
        }

        private void onLog() {
            if (context.getLogBuffer().pendingCount() >= properties.getRuntime().getExecutorLogFlushBatch()) {
                submitFlush();
            }
        }

        private void submitFlush() {
            try {
                callbackPool.execute(this::flush);
            } catch (RejectedExecutionException e) {
                log.debug("log flush rejected, fireLogId={}", request.getFireLogId());
            }
        }

        private void flush() {
            if (!flushing.compareAndSet(false, true)) {
                return;
            }
            try {
                LogRingBuffer buffer = context.getLogBuffer();
                int batchSize = Math.min(500, Math.max(1, properties.getRuntime().getExecutorLogFlushBatch()));
                while (true) {
                    List<LogRingBuffer.LogEntry> pending = buffer.pending();
                    if (pending.isEmpty()) {
                        return;
                    }
                    for (int start = 0; start < pending.size(); start += batchSize) {
                        List<LogRingBuffer.LogEntry> batch = pending.subList(start, Math.min(start + batchSize, pending.size()));
                        List<ExecutorLogStreamRequest.LogLine> lines = new ArrayList<>(batch.size());
                        for (LogRingBuffer.LogEntry entry : batch) {
                            lines.add(ExecutorLogStreamRequest.LogLine.builder()
                                    .seqNo((int) entry.seqNo())
                                    .logTime(entry.logTime())
                                    .logContent(entry.content())
                                    .build());
                        }
                        ExecutorLogStreamRequest streamRequest = ExecutorLogStreamRequest.builder()
                                .fireLogId(request.getFireLogId())
                                .seqNoStart((int) batch.get(0).seqNo())
                                .seqNoEnd((int) batch.get(batch.size() - 1).seqNo())
                                .logs(lines)
                                .build();
                        boolean ok;
                        try {
                            ok = oasisAdminClient.logStream(streamRequest);
                        } catch (Exception e) {
                            log.warn("log stream failed, fireLogId={}, seq={}..{}", request.getFireLogId(),
                                    streamRequest.getSeqNoStart(), streamRequest.getSeqNoEnd(), e);
                            return;
                        }
                        if (!ok) {
                            log.warn("admin rejected log stream, fireLogId={}, seq={}..{}", request.getFireLogId(),
                                    streamRequest.getSeqNoStart(), streamRequest.getSeqNoEnd());
                            return;
                        }
                        buffer.markFlushed(batch.get(batch.size() - 1).seqNo());
                    }
                }
            } finally {
                flushing.set(false);
            }
        }
    }

    /** 本机地址进程内只解析一次：getLocalHost 冷查询可能阻塞数秒（DNS/mDNS 超时），不能每次回调都查。 */
    private volatile String cachedLocalAddress;

    private String localAddress() {
        String address = cachedLocalAddress;
        if (address == null) {
            synchronized (this) {
                if (cachedLocalAddress == null) {
                    cachedLocalAddress = hostname() + ":" + properties.getServer().getPort();
                }
                address = cachedLocalAddress;
            }
        }
        return address;
    }

    private String hostname() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "127.0.0.1";
        }
    }

    @PreDestroy
    public void shutdown() {
        long awaitSeconds = Math.max(0, properties.getShutdown().getAwaitTerminationSeconds());
        if (worker != null) {
            worker.shutdown();
            awaitQuietly(worker, awaitSeconds);
            worker.shutdownNow();
        }
        callbackPool.shutdown();
        awaitQuietly(callbackPool, awaitSeconds);
        callbackPool.shutdownNow();
        timeoutScheduler.shutdownNow();
        logFlushScheduler.shutdownNow();
    }

    private void awaitQuietly(ExecutorService executor, long awaitSeconds) {
        try {
            executor.awaitTermination(awaitSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("await termination interrupted", e);
        }
    }
}
