package com.example.agentweb.infra.lane;

import com.example.agentweb.infra.git.GitProcessEnvCustomizer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Bounded Git CLI runner for native Lane worktrees.
 * Scrubs push credentials, disables terminal prompts, and strictly forbids {@code git push}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
final class LaneGitCommandRunner {

    private static final int DEFAULT_TIMEOUT_SECONDS = 60;
    private static final int MAX_STDOUT_BYTES = 1024 * 1024;
    private static final int MAX_STDERR_BYTES = 64 * 1024;
    private static final int BUFFER_SIZE = 4096;
    private static final int IDENTITY_ARGS_COUNT = 4;
    private static final long KILL_WAIT_SECONDS = 2L;
    private static final String ENV_TERMINAL_PROMPT = "GIT_TERMINAL_PROMPT";
    private static final String FALLBACK_AUTHOR_NAME = "agent-web";
    private static final String FALLBACK_AUTHOR_EMAIL = "agent-web@local";
    private static final List<String> CREDENTIAL_ENV_KEYS = List.of(
            "GIT_ASKPASS", "AGENT_GIT_USERNAME", "AGENT_GIT_PASSWORD", "GIT_CREDENTIAL_HELPER");
    private static final List<String> VALUE_TAKING_GIT_FLAGS = List.of(
            "-C", "-c", "--git-dir", "--work-tree", "--namespace", "--exec-path", "--super-prefix", "--config-env");

    private final GitProcessEnvCustomizer gitProcessEnvCustomizer;

    LaneGitCommandRunner(GitProcessEnvCustomizer gitProcessEnvCustomizer) {
        this.gitProcessEnvCustomizer = gitProcessEnvCustomizer;
    }

    GitResult run(Path workingDir, List<String> args) {
        return run(workingDir, args, Map.of());
    }

    GitResult run(Path workingDir, List<String> args, Map<String, String> envOverrides) {
        assertNoPushCommand(args);
        List<String> command = new ArrayList<>(args.size() + 1);
        command.add("git");
        command.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(workingDir.toFile());
        scrubAndApplyEnv(pb.environment(), envOverrides);
        return execute(pb, args);
    }

    Map<String, String> buildIdentityOnlyEnv(String userId) {
        Map<String, String> env = new HashMap<>();
        if (gitProcessEnvCustomizer != null && userId != null && !userId.isBlank()) {
            gitProcessEnvCustomizer.applyIdentityOnly(env, userId);
        }
        for (String key : CREDENTIAL_ENV_KEYS) {
            env.remove(key);
        }
        env.put(ENV_TERMINAL_PROMPT, "0");
        return env;
    }

    List<String> withCommitIdentityIfMissing(Path repoDir, Map<String, String> env, List<String> args) {
        boolean envHasIdentity = isNonBlank(env.get("GIT_AUTHOR_NAME"))
                && isNonBlank(env.get("GIT_AUTHOR_EMAIL"));
        if (envHasIdentity || hasRepoIdentity(repoDir)) {
            return args;
        }
        List<String> wrapped = new ArrayList<>(args.size() + IDENTITY_ARGS_COUNT);
        wrapped.add("-c");
        wrapped.add("user.name=" + FALLBACK_AUTHOR_NAME);
        wrapped.add("-c");
        wrapped.add("user.email=" + FALLBACK_AUTHOR_EMAIL);
        wrapped.addAll(args);
        return wrapped;
    }

    private boolean hasRepoIdentity(Path repoDir) {
        GitResult name = run(repoDir, List.of("config", "--get", "user.name"));
        GitResult email = run(repoDir, List.of("config", "--get", "user.email"));
        return name.success() && email.success()
                && isNonBlank(name.stdout()) && isNonBlank(email.stdout());
    }

    private void assertNoPushCommand(List<String> args) {
        boolean skipNext = false;
        for (String arg : args) {
            if (skipNext) {
                skipNext = false;
                continue;
            }
            if (VALUE_TAKING_GIT_FLAGS.contains(arg)) {
                skipNext = true;
                continue;
            }
            if (arg.startsWith("-")) {
                continue;
            }
            if ("push".equals(arg.toLowerCase(Locale.ROOT))) {
                throw new SecurityException("git push is strictly forbidden in Lane automation");
            }
            break;
        }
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

    private GitResult execute(ProcessBuilder pb, List<String> args) {
        try {
            Process process = pb.start();
            StreamBuffer stdout = new StreamBuffer(process.getInputStream(), MAX_STDOUT_BYTES);
            StreamBuffer stderr = new StreamBuffer(process.getErrorStream(), MAX_STDERR_BYTES);
            Thread outThread = Thread.ofVirtual().name("lane-git-out").start(stdout);
            Thread errThread = Thread.ofVirtual().name("lane-git-err").start(stderr);
            boolean finished = process.waitFor(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(KILL_WAIT_SECONDS, TimeUnit.SECONDS);
                outThread.join(TimeUnit.SECONDS.toMillis(KILL_WAIT_SECONDS));
                errThread.join(TimeUnit.SECONDS.toMillis(KILL_WAIT_SECONDS));
                throw new IllegalStateException("Git command timed out: " + safeLabel(args));
            }
            outThread.join();
            errThread.join();
            return new GitResult(process.exitValue(), stdout.text(), stderr.text());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Git command interrupted: " + safeLabel(args), ex);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to run git command: " + safeLabel(args), ex);
        }
    }

    private String safeLabel(List<String> args) {
        int end = Math.min(args.size(), 2);
        return "git " + String.join(" ", args.subList(0, end));
    }

    private static boolean isNonBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    /**
     * Outcome of a single bounded Git subprocess invocation.
     *
     * @param exitCode process exit code
     * @param stdout   captured stdout
     * @param stderr   captured stderr
     * @author zhourui
     * @since 2026-12-20
     */
    record GitResult(int exitCode, String stdout, String stderr) {

        boolean success() {
            return exitCode == 0;
        }
    }

    /**
     * Virtual-thread stream drainer capping memory usage.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    private static final class StreamBuffer implements Runnable {

        private final InputStream in;
        private final int maxBytes;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

        private StreamBuffer(InputStream in, int maxBytes) {
            this.in = in;
            this.maxBytes = maxBytes;
        }

        @Override
        public void run() {
            byte[] chunk = new byte[BUFFER_SIZE];
            try (InputStream stream = in) {
                int read;
                while ((read = stream.read(chunk)) != -1) {
                    int remaining = maxBytes - buffer.size();
                    if (remaining > 0) {
                        buffer.write(chunk, 0, Math.min(read, remaining));
                    }
                }
            } catch (IOException ignored) {
                // Process stream closed.
            }
        }

        private String text() {
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }
}
