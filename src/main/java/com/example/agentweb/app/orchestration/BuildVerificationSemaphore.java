package com.example.agentweb.app.orchestration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Fair concurrency limiter protecting host CPU and memory during parallel
 * build and verification commands (D-08).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class BuildVerificationSemaphore {

    /** Default max concurrent build/verification executions. */
    public static final int DEFAULT_MAX_CONCURRENT_BUILDS = 2;

    private final int maxPermits;
    private final Semaphore semaphore;

    /**
     * Creates a fair build/verification semaphore.
     *
     * @param maxPermits maximum concurrent builds, must be {@code >= 1}
     */
    public BuildVerificationSemaphore(
            @Value("${agent.orchestration.max-concurrent-builds:2}") int maxPermits) {
        if (maxPermits < 1) {
            throw new IllegalArgumentException("maxPermits must be at least 1");
        }
        this.maxPermits = maxPermits;
        this.semaphore = new Semaphore(maxPermits, true);
    }

    /**
     * Acquires a permit, waiting fairly in FIFO order until available.
     *
     * @return idempotent auto-closeable lease
     * @throws InterruptedException if interrupted while waiting
     */
    public Lease acquire() throws InterruptedException {
        semaphore.acquire();
        return new Lease(semaphore);
    }

    /**
     * Attempts to acquire a permit within the supplied timeout.
     *
     * @param timeout maximum wait duration
     * @return lease if acquired, or empty on timeout
     * @throws InterruptedException if interrupted while waiting
     */
    public Optional<Lease> tryAcquire(Duration timeout) throws InterruptedException {
        if (semaphore.tryAcquire(Math.max(0L, timeout.toMillis()), TimeUnit.MILLISECONDS)) {
            return Optional.of(new Lease(semaphore));
        }
        return Optional.empty();
    }

    /**
     * Returns remaining available permits.
     *
     * @return available permit count
     */
    public int availablePermits() {
        return semaphore.availablePermits();
    }

    /**
     * Returns configured maximum permits.
     *
     * @return max permits
     */
    public int maxPermits() {
        return maxPermits;
    }

    /**
     * Idempotent permit lease; calling {@link #close()} multiple times releases only once.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    public static final class Lease implements AutoCloseable {

        private final Semaphore semaphore;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private Lease(Semaphore semaphore) {
            this.semaphore = semaphore;
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                semaphore.release();
            }
        }
    }
}
