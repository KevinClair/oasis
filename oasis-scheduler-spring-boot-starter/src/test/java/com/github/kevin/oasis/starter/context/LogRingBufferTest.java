package com.github.kevin.oasis.starter.context;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LogRingBufferTest {

    @Test
    void assignsMonotonicSeqNoAndDrainsPending() {
        LogRingBuffer buffer = new LogRingBuffer(4);
        buffer.append(10L, "a");
        buffer.append(20L, "b");

        List<LogRingBuffer.LogEntry> pending = buffer.pending();
        assertEquals(2, pending.size());
        assertEquals(1, pending.get(0).seqNo());
        assertEquals(2, pending.get(1).seqNo());
        assertEquals(2, buffer.pendingCount());

        buffer.markFlushed(1);
        assertEquals(1, buffer.pendingCount());
        assertEquals(2, buffer.pending().get(0).seqNo());
    }

    @Test
    void capacityOverwritesOldestEntries() {
        LogRingBuffer buffer = new LogRingBuffer(2);
        buffer.append(1L, "a");
        buffer.append(2L, "b");
        buffer.append(3L, "c");

        List<LogRingBuffer.LogEntry> snapshot = buffer.snapshot();
        assertEquals(2, snapshot.size());
        assertEquals(2, snapshot.get(0).seqNo());
        assertEquals(3, snapshot.get(1).seqNo());
    }
}
