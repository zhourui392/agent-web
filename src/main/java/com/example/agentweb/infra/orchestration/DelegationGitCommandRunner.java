package com.example.agentweb.infra.orchestration;

import com.example.agentweb.infra.git.GitProcessEnvCustomizer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Executes bounded Git subprocesses with separate stdout/stderr capture, virtual-thread
 * stream draining, credential scrubbing, and optional identity-only commit env injection.
 *
 * @author zhourui
 * @since 2026-12-19
 */
final class DelegationGitCommandRunner {

    static final int DEFAULT_TIMEOUT_SECONDS = 60;
    private static final int DEFAULT_MAX_BYTES = 1024 * 1024;
    private static final int DEFAULT_STDERR_MAX_BYTES = 64 * 1024;
    private static final int STREAM_BUFFER_SIZE = 4096;
    private static final int IDENTITY_ARGS_COUNT = 4;
    private static final int COMMAND_LABEL_LIMIT = 3;
    private static final long KILL_WAIT_SECONDS = 2L;
    private static final String ENV_TERMINAL_PROMPT = "GIT_TERMINAL_PROMPT";
    private static final String ENV_GIT_AUTHOR_NAME = "GIT_AUTHOR_NAME";
    private static final String ENV_GIT_AUTHOR_EMAIL = "GIT_AUTHOR_EMAIL";
    private static final String FALLBACK_AUTHOR_NAME = "agent-web";
    private static final String FALLBACK_AUTHOR_EMAIL = "agent-web@local";
    private static final List<String> CREDENTIAL_ENV_KEYS = List.of(
            "GIT_ASKPASS",
            "AGENT_GIT_USERNAME",
            "AGENT_GIT_PASSWORD",
            "GIT_CREDENTIAL_HELPER");

    private final GitProcessEnvCustomizer gitProcessEnvCustomizer;

    DelegationGitCommandRunner(GitProcessEnvCustomizer gitProcessEnvCustomizer) {
        this.gitProcessEnvCustomizer = gitProcessEnvCustomizer;
    }

    GitCommandResult run(Path workingDir, List<String> args) {
        return run(workingDir, args, baseEnvironment(), DEFAULT_MAX_BYTES);
    }

    GitCommandResult run(Path workingDir, List<String> args, int maxStdoutBytes) {
        return run(workingDir, args, baseEnvironment(), maxStdoutBytes);
    }

    GitCommandResult run(Path workingDir, List<String> args, Map<String, String> envOverrides) {
        return run(workingDir, args, envOverrides, DEFAULT_MAX_BYTES);
    }

    GitCommandResult run(Path workingDir,
                         List<String> args,
                         Map<String, String> envOverrides,
                         int maxStdoutBytes) {
        List<String> command = new ArrayList<>(args.size() + 1);
        command.add("git");
        command.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(workingDir.toFile());
        scrubAndApplyEnv(pb.environment(), envOverrides);
        return executeProcess(pb, maxStdoutBytes, command);
    }

    Map<String, String> buildIdentityOnlyEnv(String userId) {
        Map<String, String> env = new HashMap<>();
        gitProcessEnvCustomizer.applyIdentityOnly(env, userId);
        for (String key : CREDENTIAL_ENV_KEYS) {
            env.remove(key);
        }
        env.put(ENV_TERMINAL_PROMPT, "0");
        return env;
    }

    List<String> buildCommitCommand(Path repoDir, Map<String, String> env, List<String> gitArgs) {
        if (hasCommitIdentity(repoDir, env)) {
            return gitArgs;
        }
        List<String> wrapped = new ArrayList<>(gitArgs.size() + IDENTITY_ARGS_COUNT);
        wrapped.add("-c");
        wrapped.add("user.name=" + FALLBACK_AUTHOR_NAME);
        wrapped.add("-c");
        wrapped.add("user.email=" + FALLBACK_AUTHOR_EMAIL);
        wrapped.addAll(gitArgs);
        return wrapped;
    }

    private boolean hasCommitIdentity(Path repoDir, Map<String, String> env) {
        if (isNonBlank(env.get(ENV_GIT_AUTHOR_NAME)) && isNonBlank(env.get(ENV_GIT_AUTHOR_EMAIL))) {
            return true;
        }
        GitCommandResult name = run(repoDir, List.of("config", "--get", "user.name"));
        GitCommandResult email = run(repoDir, List.of("config", "--get", "user.email"));
        return name.isSuccess() && email.isSuccess()
                && isNonBlank(name.stdout()) && isNonBlank(email.stdout());
    }

    private Map<String, String> baseEnvironment() {
        Map<String, String> env = new HashMap<>();
        env.put(ENV_TERMINAL_PROMPT, "0");
        return env;
    }

    private void scrubAndApplyEnv(Map<String, String> target, Map<String, String> overrides) {
        for (String key : CREDENTIAL_ENV_KEYS) {
            target.remove(key);
        }
        target.put(ENV_TERMINAL_PROMPT, "0");
        if (overrides != null) {
            target.putAll(overrides);
        }
        for (String key : CREDENTIAL_ENV_KEYS) {
            target.remove(key);
        }
    }

    private GitCommandResult executeProcess(ProcessBuilder pb,
                                            int maxStdoutBytes,
                                            List<String> command) {
        try {
            Process process = pb.start();
            StreamCapture stdoutCapture = new StreamCapture(process.getInputStream(), maxStdoutBytes);
            StreamCapture stderrCapture = new StreamCapture(
                    process.getErrorStream(), DEFAULT_STDERR_MAX_BYTES);
            Thread outThread = startDrainer(stdoutCapture, "delegation-git-out");
            Thread errThread = startDrainer(stderrCapture, "delegation-git-err");
            boolean finished = process.waitFor(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                destroyAndJoin(process, outThread, errThread);
                throw new IllegalStateException("Git command timed out: " + safeCommandLabel(command));
            }
            outThread.join();
            errThread.join();
            return new GitCommandResult(
                    process.exitValue(),
                    stdoutCapture.text(),
                    stderrCapture.text(),
                    stdoutCapture.truncated);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Git command interrupted: " + safeCommandLabel(command), ex);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to execute git command: "
                    + safeCommandLabel(command), ex);
        }
    }

    private Thread startDrainer(StreamCapture capture, String name) {
        return Thread.ofVirtual().name(name).start(capture);
    }

    private void destroyAndJoin(Process process, Thread outThread, Thread errThread)
            throws InterruptedException {
        process.destroyForcibly();
        process.waitFor(KILL_WAIT_SECONDS, TimeUnit.SECONDS);
        outThread.join(TimeUnit.SECONDS.toMillis(KILL_WAIT_SECONDS));
        errThread.join(TimeUnit.SECONDS.toMillis(KILL_WAIT_SECONDS));
    }

    private String safeCommandLabel(List<String> command) {
        int end = Math.min(command.size(), COMMAND_LABEL_LIMIT);
        return String.join(" ", command.subList(0, end));
    }

    private static boolean isNonBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    /**
     * Captured result of a single Git subprocess execution.
     *
     * @param exitCode        process exit code
     * @param stdout          captured standard output
     * @param stderr          captured standard error
     * @param stdoutTruncated {@code true} if stdout exceeded the configured byte limit
     * @author zhourui
     * @since 2026-12-19
     */
    record GitCommandResult(int exitCode, String stdout, String stderr, boolean stdoutTruncated) {

        boolean isSuccess() {
            return exitCode == 0;
        }
    }

    /**
     * Bounded stream reader used on virtual threads to drain subprocess output.
     *
     * @since 2026-12-19
     */
    private static final class StreamCapture implements Runnable {

        private final InputStream inputStream;
        private final int maxBytes;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private volatile boolean truncated;

        private StreamCapture(InputStream inputStream, int maxBytes) {
            this.inputStream = inputStream;
            this.maxBytes = Math.max(0, maxBytes);
        }

        @Override
        public void run() {
            byte[] chunk = new byte[STREAM_BUFFER_SIZE];
            try (InputStream in = inputStream) {
                int read;
                while ((read = in.read(chunk)) != -1) {
                    appendChunk(chunk, read);
                }
            } catch (IOException ignored) {
                // Stream closed on process termination.
            }
        }

        private void appendChunk(byte[] chunk, int read) {
            int remaining = maxBytes - buffer.size();
            if (remaining <= 0) {
                truncated = true;
                return;
            }
            if (read <= remaining) {
                buffer.write(chunk, 0, read);
                return;
            }
            buffer.write(chunk, 0, remaining);
            truncated = true;
        }

        private String text() {
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }
}
