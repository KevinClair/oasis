package com.github.kevin.oasis.starter.context;

import java.util.ArrayList;
import java.util.List;

/**
 * 固定容量日志环形缓冲区。
 * <p>
 * 每条日志分配单调递增 seqNo；增量上报成功后通过 {@link #markFlushed(long)} 推进游标。
 * 容量不足时覆盖最旧日志，避免长时间任务撑爆内存。
 */
public class LogRingBuffer {

    private final LogEntry[] entries;
    private final int capacity;

    private int head;
    private int size;
    private long nextSeqNo = 1;
    private long flushedSeqNo;

    public LogRingBuffer(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("log buffer capacity must be positive");
        }
        this.capacity = capacity;
        this.entries = new LogEntry[capacity];
    }

    public synchronized void append(long logTime, String content) {
        entries[head] = new LogEntry(nextSeqNo++, logTime, content);
        head = (head + 1) % capacity;
        if (size < capacity) {
            size++;
        }
    }

    /** 当前尚未确认上报的日志条数。 */
    public synchronized int pendingCount() {
        int count = 0;
        int start = (head - size + capacity) % capacity;
        for (int i = 0; i < size; i++) {
            LogEntry entry = entries[(start + i) % capacity];
            if (entry.seqNo() > flushedSeqNo) {
                count++;
            }
        }
        return count;
    }

    /** 按 seqNo 升序返回尚未确认上报的日志快照。 */
    public synchronized List<LogEntry> pending() {
        List<LogEntry> result = new ArrayList<>();
        int start = (head - size + capacity) % capacity;
        for (int i = 0; i < size; i++) {
            LogEntry entry = entries[(start + i) % capacity];
            if (entry.seqNo() > flushedSeqNo) {
                result.add(entry);
            }
        }
        return result;
    }

    /** 确认 seqNo 及之前的日志已成功上报。 */
    public synchronized void markFlushed(long seqNo) {
        flushedSeqNo = Math.max(flushedSeqNo, seqNo);
    }

    public synchronized long flushedSeqNo() {
        return flushedSeqNo;
    }

    /** 当前缓冲区内的全部日志快照。 */
    public synchronized List<LogEntry> snapshot() {
        List<LogEntry> result = new ArrayList<>(size);
        int start = (head - size + capacity) % capacity;
        for (int i = 0; i < size; i++) {
            result.add(entries[(start + i) % capacity]);
        }
        return result;
    }

    public record LogEntry(long seqNo, long logTime, String content) {}
}
