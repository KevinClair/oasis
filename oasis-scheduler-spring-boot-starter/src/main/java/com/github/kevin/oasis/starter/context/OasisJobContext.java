package com.github.kevin.oasis.starter.context;

import lombok.Getter;

import java.util.List;

/**
 * Runtime context passed to handlers.
 */
@Getter
public class OasisJobContext {

    private static final int DEFAULT_LOG_BUFFER_SIZE = 1000;

    private final Long fireLogId;

    private final Integer attemptNo;

    private final String triggerParam;

    private final LogRingBuffer logBuffer;

    private volatile Runnable logListener;

    public OasisJobContext(Long fireLogId, Integer attemptNo, String triggerParam) {
        this(fireLogId, attemptNo, triggerParam, DEFAULT_LOG_BUFFER_SIZE);
    }

    public OasisJobContext(Long fireLogId, Integer attemptNo, String triggerParam, int logBufferSize) {
        this.fireLogId = fireLogId;
        this.attemptNo = attemptNo;
        this.triggerParam = triggerParam;
        this.logBuffer = new LogRingBuffer(logBufferSize);
    }

    public void log(String message) {
        logBuffer.append(System.currentTimeMillis(), message);
        Runnable listener = logListener;
        if (listener != null) {
            listener.run();
        }
    }

    public void setLogListener(Runnable logListener) {
        this.logListener = logListener;
    }

    public List<LogLine> getLogs() {
        return logBuffer.snapshot().stream()
                .map(entry -> new LogLine(entry.logTime(), entry.content()))
                .toList();
    }

    public record LogLine(Long time, String content) {}
}
