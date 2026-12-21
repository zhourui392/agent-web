package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.orchestration.WorkflowCommandRunner.CommandExecutionRequest;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner.CommandExecutionResult;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner.CommandTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests {@link L2SharedEnvironmentLock} FIFO serialization and release-on-error (T16),
 * {@link BuildVerificationSemaphore}, and {@link WorkflowCommandRunner} safety guards.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class WorkflowCommandRunnerAndLocksTest {

    @TempDir
    Path tempDir;

    @Test
    void serializesL2SharedEnvRunsWithoutOverlapAndReleasesOnException() throws Exception {
        L2SharedEnvironmentLock lock = new L2SharedEnvironmentLock();
        AtomicInteger concurrent = new AtomicInteger();
        AtomicInteger maxObserved = new AtomicInteger();
        List<long[]> intervals = new CopyOnWriteArrayList<>();
        CountDownLatch startedFirst = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                try (L2SharedEnvironmentLock.Lease ignored = lock.acquire("bj-test")) {
                    startedFirst.countDown();
                    int c = concurrent.incrementAndGet();
                    maxObserved.accumulateAndGet(c, Math::max);
                    long start = System.nanoTime();
                    Thread.sleep(60);
                    intervals.add(new long[]{start, System.nanoTime()});
                    concurrent.decrementAndGet();
                    throw new IllegalStateException("simulated L2 failure");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(startedFirst.await(2, TimeUnit.SECONDS));
            Future<?> f2 = pool.submit(() -> {
                try (L2SharedEnvironmentLock.Lease ignored = lock.acquire("bj-test")) {
                    int c = concurrent.incrementAndGet();
                    maxObserved.accumulateAndGet(c, Math::max);
                    long start = System.nanoTime();
                    Thread.sleep(30);
                    intervals.add(new long[]{start, System.nanoTime()});
                    concurrent.decrementAndGet();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            });
            assertThrows(Exception.class, () -> f1.get(3, TimeUnit.SECONDS));
            f2.get(3, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, maxObserved.get(), "L2 runs must be strictly serialized");
        assertEquals(2, intervals.size());
        assertTrue(intervals.get(1)[0] >= intervals.get(0)[1], "Second interval must start after first ends");
        assertFalse(lock.isLocked("bj-test"));
    }

    @Test
    void blocksGitPushInjectsShellEnvTruncatesOutputAndKillsOnTimeout() throws Exception {
        BuildVerificationSemaphore sem = new BuildVerificationSemaphore(2);
        L2SharedEnvironmentLock l2Lock = new L2SharedEnvironmentLock();
        WorkflowCommandRunner runner = new WorkflowCommandRunner(sem, l2Lock);

        assertThrows(SecurityException.class, () -> runner.execute(new CommandExecutionRequest(
                "git push origin main", CommandTier.L0, tempDir, List.of(tempDir),
                Map.of(), null, Duration.ofSeconds(5), 1024)));
        assertThrows(SecurityException.class, () -> runner.execute(new CommandExecutionRequest(
                "echo ok && git -C . push", CommandTier.L0, tempDir, List.of(tempDir),
                Map.of(), null, Duration.ofSeconds(5), 1024)));
        assertThrows(SecurityException.class, () -> runner.execute(new CommandExecutionRequest(
                "echo $(git -c foo=bar push origin HEAD)", CommandTier.L0, tempDir, List.of(tempDir),
                Map.of(), null, Duration.ofSeconds(5), 1024)));
        CommandExecutionResult benignResult = runner.execute(new CommandExecutionRequest(
                "echo \"push notification\"", CommandTier.L0, tempDir, List.of(tempDir),
                Map.of(), null, Duration.ofSeconds(5), 1024));
        assertEquals(0, benignResult.exitCode());

        CommandExecutionResult envResult = runner.execute(new CommandExecutionRequest(
                "echo \"tag=$VIBE_TAG\"", CommandTier.L1, tempDir, List.of(tempDir),
                Map.of("VIBE_TAG", "vv-demo"), null, Duration.ofSeconds(5), 1024));
        assertEquals(0, envResult.exitCode());
        assertFalse(envResult.timedOut());
        assertTrue(envResult.outputTail().contains("tag=vv-demo"));

        CommandExecutionResult truncResult = runner.execute(new CommandExecutionRequest(
                "printf '0123456789ABCDEFGH'", CommandTier.L0, tempDir, List.of(tempDir),
                Map.of(), null, Duration.ofSeconds(5), 8));
        assertEquals("ABCDEFGH", truncResult.outputTail());

        CommandExecutionResult timeoutResult = runner.execute(new CommandExecutionRequest(
                "sleep 5", CommandTier.L0, tempDir, List.of(tempDir),
                Map.of(), null, Duration.ofMillis(120), 1024));
        assertTrue(timeoutResult.timedOut());
        assertEquals(-1, timeoutResult.exitCode());
        assertEquals(2, sem.availablePermits());
    }
}
