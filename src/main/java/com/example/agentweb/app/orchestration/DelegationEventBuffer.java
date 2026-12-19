package com.example.agentweb.app.orchestration;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Memory batching buffer for high-frequency {@code delegation_delta} chunks.
 * Flushes every 200ms or when buffered UTF-8 bytes reach 4KB to prevent SQLite
 * write-lock contention under concurrent role agents.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
public class DelegationEventBuffer {

    /** Periodic flush window in milliseconds. */
    public static final long FLUSH_INTERVAL_MS = 200L;
    /** Byte threshold triggering an immediate flush. */
    public static final int FLUSH_THRESHOLD_BYTES = 4096;

    private static final Logger LOG = LoggerFactory.getLogger(DelegationEventBuffer.class);

    private final DelegationStateStore stateStore;
    private final ConcurrentMap<String, BufferEntry> buffers = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler;

    /**
     * Constructs the event batching buffer and starts its periodic flush timer.
     *
     * @param stateStore transactional state store persisting batched output chunks
     */
    public DelegationEventBuffer(DelegationStateStore stateStore) {
        this.stateStore = stateStore;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "delegation-event-flusher");
            thread.setDaemon(true);
            return thread;
        });
        this.scheduler.scheduleWithFixedDelay(
                this::flushAllSafely, FLUSH_INTERVAL_MS, FLUSH_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    /**
     * Buffers an incremental output chunk and flushes immediately once the
     * 4KB threshold is reached.
     *
     * @param delegationId delegation ID
     * @param delta        incremental output text
     */
    public void append(String delegationId, String delta) {
        if (delegationId == null || delta == null || delta.isEmpty()) {
            return;
        }
        BufferEntry entry = buffers.computeIfAbsent(delegationId, ignored -> new BufferEntry());
        String ready = entry.append(delta, FLUSH_THRESHOLD_BYTES);
        if (ready != null) {
            stateStore.flushOutputBatch(delegationId, ready);
        }
    }

    /**
     * Synchronously drains and persists any buffered output for a delegation.
     * Must be invoked before terminal state transitions so no output is lost.
     *
     * @param delegationId delegation ID
     */
    public void flushNow(String delegationId) {
        if (delegationId == null) {
            return;
        }
        BufferEntry entry = buffers.get(delegationId);
        if (entry == null) {
            return;
        }
        String pending = entry.drain();
        if (pending != null) {
            stateStore.flushOutputBatch(delegationId, pending);
        }
        if (entry.isEmpty()) {
            buffers.remove(delegationId, entry);
        }
    }

    /**
     * Flushes all buffered delegations and stops the background flush scheduler.
     */
    @PreDestroy
    public void close() {
        scheduler.shutdownNow();
        flushAllSafely();
    }

    private void flushAllSafely() {
        List<String> ids = new ArrayList<>(buffers.keySet());
        for (String id : ids) {
            try {
                flushNow(id);
            } catch (RuntimeException ex) {
                LOG.warn("delegation-event-flush-failed delegationId={} reason={}",
                        id, ex.getMessage());
            }
        }
    }

    /**
     * Thread-safe accumulator for one delegation's pending output text.
     *
     * @since 2026-12-19
     */
    private static final class BufferEntry {

        private final StringBuilder text = new StringBuilder();
        private int byteCount;

        private synchronized String append(String delta, int thresholdBytes) {
            text.append(delta);
            byteCount += delta.getBytes(StandardCharsets.UTF_8).length;
            if (byteCount >= thresholdBytes) {
                return drainLocked();
            }
            return null;
        }

        private synchronized String drain() {
            return drainLocked();
        }

        private synchronized boolean isEmpty() {
            return text.isEmpty();
        }

        private String drainLocked() {
            if (text.isEmpty()) {
                return null;
            }
            String flushed = text.toString();
            text.setLength(0);
            byteCount = 0;
            return flushed;
        }
    }
}
