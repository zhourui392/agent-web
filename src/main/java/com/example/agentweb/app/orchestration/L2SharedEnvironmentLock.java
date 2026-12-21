package com.example.agentweb.app.orchestration;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Per-{@code sharedEnvKey} fair FIFO mutex serializing L2 verification runs
 * against shared test environments (D-08, T16).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class L2SharedEnvironmentLock {

    private final ConcurrentMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    /**
     * Acquires the fair mutex for {@code sharedEnvKey}, blocking in FIFO order.
     *
     * @param sharedEnvKey shared environment identifier
     * @return idempotent auto-closeable lease
     * @throws InterruptedException if interrupted while waiting
     */
    public Lease acquire(String sharedEnvKey) throws InterruptedException {
        ReentrantLock lock = lockFor(sharedEnvKey);
        lock.lockInterruptibly();
        return new Lease(lock);
    }

    /**
     * Attempts to acquire the fair mutex within {@code timeout}.
     *
     * @param sharedEnvKey shared environment identifier
     * @param timeout      maximum wait duration
     * @return lease if acquired, or empty on timeout
     * @throws InterruptedException if interrupted while waiting
     */
    public Optional<Lease> tryAcquire(String sharedEnvKey, Duration timeout) throws InterruptedException {
        ReentrantLock lock = lockFor(sharedEnvKey);
        if (lock.tryLock(Math.max(0L, timeout.toMillis()), TimeUnit.MILLISECONDS)) {
            return Optional.of(new Lease(lock));
        }
        return Optional.empty();
    }

    /**
     * Returns whether the given environment key is currently held.
     *
     * @param sharedEnvKey shared environment identifier
     * @return {@code true} if locked
     */
    public boolean isLocked(String sharedEnvKey) {
        ReentrantLock lock = locks.get(normalizeKey(sharedEnvKey));
        return lock != null && lock.isLocked();
    }

    private ReentrantLock lockFor(String sharedEnvKey) {
        String key = normalizeKey(sharedEnvKey);
        return locks.computeIfAbsent(key, ignored -> new ReentrantLock(true));
    }

    private static String normalizeKey(String key) {
        if (key == null || key.trim().isEmpty()) {
            throw new IllegalArgumentException("sharedEnvKey must not be blank");
        }
        return key.trim();
    }

    /**
     * Idempotent environment mutex lease.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    public static final class Lease implements AutoCloseable {

        private final ReentrantLock lock;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private Lease(ReentrantLock lock) {
            this.lock = lock;
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true) && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}
