package com.example.agentweb.app.orchestration;

import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Deterministic shell command executor for L0/L1/L2 verification and design gate checks.
 * Enforces cwd allowlisting, forbids {@code git push}, injects Lane {@code shellEnv},
 * acquires {@link BuildVerificationSemaphore} and {@link L2SharedEnvironmentLock} (for L2),
 * kills the full process tree on timeout, and tail-truncates output (D-08, P4).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowCommandRunner {

    private static final int DEFAULT_MAX_OUTPUT_BYTES = 65_536;
    private static final int DEFAULT_TIMEOUT_MINUTES = 10;
    private static final int DRAIN_JOIN_SECONDS = 2;
    private static final int READ_CHUNK_SIZE = 4096;
    private static final int TIMEOUT_EXIT_CODE = -1;
    private static final Pattern GIT_PUSH_PATTERN = Pattern.compile(
            "(?i)(^|[;&|(\n`]\\s*|\\bsudo\\s+|\\benv\\s+(?:\\S+=\\S+\\s+)*)"
                    + "git\\s+(?:(?:-C|-c|--git-dir|--work-tree|--exec-path|--namespace|--super-prefix)"
                    + "\\s+\\S+\\s+|-\\S+\\s+)*push(\\s|$|[;&|)`])");

    private final BuildVerificationSemaphore buildSemaphore;
    private final L2SharedEnvironmentLock l2EnvLock;

    /**
     * Constructs the command runner with shared concurrency guards.
     *
     * @param buildSemaphore build/verification concurrency semaphore
     * @param l2EnvLock      per-shared-env FIFO mutex for L2 checks
     */
    public WorkflowCommandRunner(BuildVerificationSemaphore buildSemaphore,
                                 L2SharedEnvironmentLock l2EnvLock) {
        this.buildSemaphore = Objects.requireNonNull(buildSemaphore, "buildSemaphore");
        this.l2EnvLock = Objects.requireNonNull(l2EnvLock, "l2EnvLock");
    }

    /**
     * Executes a single verification command under appropriate concurrency locks.
     *
     * @param request execution parameters
     * @return immutable command result with exit code and tail-truncated output
     * @throws InterruptedException if interrupted while acquiring locks or awaiting process exit
     */
    public CommandExecutionResult execute(CommandExecutionRequest request) throws InterruptedException {
        Objects.requireNonNull(request, "request");
        String command = requireSafeCommand(request.command());
        Path cwd = validateCwd(request.workingDir(), request.allowedRoots());
        int maxBytes = request.maxOutputBytes() <= 0 ? DEFAULT_MAX_OUTPUT_BYTES : request.maxOutputBytes();
        Duration timeout = request.timeout() == null ? Duration.ofMinutes(DEFAULT_TIMEOUT_MINUTES) : request.timeout();
        L2SharedEnvironmentLock.Lease l2Lease = acquireL2IfNeeded(request.tier(), request.sharedEnvKey());
        try (L2SharedEnvironmentLock.Lease ignoredL2 = l2Lease;
             BuildVerificationSemaphore.Lease ignoredBuild = buildSemaphore.acquire()) {
            return runProcess(command, request, cwd, timeout, maxBytes);
        }
    }

    private L2SharedEnvironmentLock.Lease acquireL2IfNeeded(CommandTier tier, String sharedEnvKey)
            throws InterruptedException {
        if (tier == CommandTier.L2 && sharedEnvKey != null && !sharedEnvKey.isBlank()) {
            return l2EnvLock.acquire(sharedEnvKey);
        }
        return null;
    }

    private CommandExecutionResult runProcess(String command, CommandExecutionRequest request,
                                              Path cwd, Duration timeout, int maxBytes)
            throws InterruptedException {
        long startMs = System.currentTimeMillis();
        ProcessBuilder pb = new ProcessBuilder("sh", "-lc", command);
        pb.directory(cwd.toFile());
        pb.redirectErrorStream(true);
        if (request.shellEnv() != null && !request.shellEnv().isEmpty()) {
            pb.environment().putAll(request.shellEnv());
        }
        Process process;
        try {
            process = pb.start();
        } catch (IOException ex) {
            return new CommandExecutionResult(command, request.tier(), TIMEOUT_EXIT_CODE, false,
                    "Failed to start command: " + ex.getMessage(), System.currentTimeMillis() - startMs);
        }
        TailCapture capture = new TailCapture(maxBytes);
        Thread reader = Thread.ofVirtual().start(() -> capture.drain(process.getInputStream()));
        boolean finished = process.waitFor(Math.max(1L, timeout.toMillis()), TimeUnit.MILLISECONDS);
        if (!finished) {
            destroyProcessTree(process);
            reader.join(TimeUnit.SECONDS.toMillis(DRAIN_JOIN_SECONDS));
            return new CommandExecutionResult(command, request.tier(), TIMEOUT_EXIT_CODE, true,
                    capture.toText(), System.currentTimeMillis() - startMs);
        }
        reader.join(TimeUnit.SECONDS.toMillis(DRAIN_JOIN_SECONDS));
        return new CommandExecutionResult(command, request.tier(), process.exitValue(), false,
                capture.toText(), System.currentTimeMillis() - startMs);
    }

    private static void destroyProcessTree(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private static String requireSafeCommand(String command) {
        if (command == null || command.trim().isEmpty()) {
            throw new IllegalArgumentException("command must not be blank");
        }
        String trimmed = command.trim();
        if (GIT_PUSH_PATTERN.matcher(trimmed).find()) {
            throw new SecurityException("git push is strictly forbidden in workflow commands");
        }
        return trimmed;
    }

    private static Path validateCwd(Path rawCwd, List<Path> allowedRoots) {
        if (rawCwd == null) {
            throw new IllegalArgumentException("workingDir must not be null");
        }
        Path realCwd;
        try {
            realCwd = rawCwd.toRealPath();
        } catch (IOException ex) {
            throw new IllegalArgumentException("workingDir does not exist or cannot be resolved: " + rawCwd, ex);
        }
        if (!Files.isDirectory(realCwd)) {
            throw new IllegalArgumentException("workingDir is not a directory: " + realCwd);
        }
        if (allowedRoots != null && !allowedRoots.isEmpty() && !isWithinAllowedRoots(realCwd, allowedRoots)) {
            throw new SecurityException("workingDir is outside allowed roots: " + realCwd);
        }
        return realCwd;
    }

    private static boolean isWithinAllowedRoots(Path realCwd, List<Path> allowedRoots) {
        for (Path root : allowedRoots) {
            try {
                if (realCwd.startsWith(root.toRealPath())) {
                    return true;
                }
            } catch (IOException ignored) {
                // skip unresolvable allowlist entry
            }
        }
        return false;
    }

    /** Verification command tier determining lock acquisition.
     * @author zhourui
     * @since 2026-12-20 */
    public enum CommandTier {
        /** Offline static/unit check. */
        L0,
        /** Isolated Lane port/tag integration check. */
        L1,
        /** Shared test-environment check serialized by {@link L2SharedEnvironmentLock}. */
        L2
    }

    /** Execution request for {@link #execute(CommandExecutionRequest)}.
     * @param command shell command text
     * @param tier verification tier
     * @param workingDir execution directory
     * @param allowedRoots allowlisted root directories
     * @param shellEnv lane environment variables to inject
     * @param sharedEnvKey mutex key for {@link CommandTier#L2}
     * @param timeout max execution duration
     * @param maxOutputBytes tail truncation cap
     * @since 2026-12-20 */
    public record CommandExecutionRequest(
            String command,
            CommandTier tier,
            Path workingDir,
            List<Path> allowedRoots,
            Map<String, String> shellEnv,
            String sharedEnvKey,
            Duration timeout,
            int maxOutputBytes) {
    }

    /** Immutable result returned by {@link #execute(CommandExecutionRequest)}.
     * @param command executed command
     * @param tier verification tier
     * @param exitCode process exit code ({@code -1} on timeout/start error)
     * @param timedOut whether process exceeded timeout
     * @param outputTail tail-truncated combined stdout/stderr
     * @param durationMillis wall-clock duration in milliseconds
     * @since 2026-12-20 */
    public record CommandExecutionResult(
            String command,
            CommandTier tier,
            int exitCode,
            boolean timedOut,
            String outputTail,
            long durationMillis) {
    }

    /** Bounded tail buffer for combined subprocess output.
     * @since 2026-12-20 */
    private static final class TailCapture {
        private final int maxBytes;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

        private TailCapture(int maxBytes) {
            this.maxBytes = maxBytes;
        }

        private void drain(InputStream in) {
            byte[] chunk = new byte[READ_CHUNK_SIZE];
            try (InputStream stream = in) {
                int read;
                while ((read = stream.read(chunk)) != -1) {
                    append(chunk, read);
                }
            } catch (IOException ignored) {
                // process terminated while draining pipe
            }
        }

        private synchronized void append(byte[] chunk, int len) {
            buffer.write(chunk, 0, len);
            if (buffer.size() > maxBytes) {
                byte[] all = buffer.toByteArray();
                buffer.reset();
                buffer.write(all, all.length - maxBytes, maxBytes);
            }
        }

        private synchronized String toText() {
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }
}
