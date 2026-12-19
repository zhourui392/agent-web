package com.example.agentweb.infra.agentrun;

import com.example.agentweb.app.agentrun.port.AgentGateway;
import com.example.agentweb.app.agentrun.port.AgentStreamResult;
import com.example.agentweb.app.agentrun.port.HistoryDeliveryMode;
import com.example.agentweb.config.EnvProperties;
import com.example.agentweb.config.cli.AgentCliProperties;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.infra.cli.AntigravityCliDialect;
import com.example.agentweb.infra.cli.AntigravityExecutableResolver;
import com.example.agentweb.infra.cli.BuildContext;
import com.example.agentweb.infra.git.GitProcessEnvCustomizer;
import com.example.agentweb.infra.runtime.AgentProcessKernel;
import com.example.agentweb.infra.runtime.ProcessEnvironmentSanitizer;
import com.example.agentweb.infra.runtime.StreamProcessWatchdog;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * 兼容旧版 {@link AgentGateway} 端口（定时任务与回退 ChatRunExecutor）的路由适配器。
 *
 * <p>在不修改既有 {@link CliAgentRuntime} 的前提下，将 {@link AgentType#ANTIGRAVITY}
 * 路由到 {@link AntigravityCliDialect} 无头流式子进程执行，其余类型直接委托原实现。</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
@Primary
public class RoutingLegacyAgentGateway implements AgentGateway {

    private static final long EXIT_WAIT_SECONDS = 2L;
    private static final long DRAIN_GRACE_MILLIS = 200L;
    private static final long DEFAULT_MAX_OUTPUT_BYTES = 10L * 1024L * 1024L;
    private static final String OUTPUT_LIMIT_MARKER = "[output-limit]";
    private static final String DEFAULT_SESSION_KEY = "legacy-run";

    private final CliAgentRuntime codexDelegate;
    private final AgentCliProperties cliProperties;
    private final EnvProperties envProperties;
    private final GitProcessEnvCustomizer gitEnvCustomizer;
    private final AntigravityCliDialect antigravityDialect;
    private final ProcessEnvironmentSanitizer environmentSanitizer = new ProcessEnvironmentSanitizer();
    private final ConcurrentMap<String, Process> activeAntigravityProcesses = new ConcurrentHashMap<>();
    private final ScheduledExecutorService watchdogScheduler;

    /**
     * 构造兼容旧版网关的路由适配器。
     *
     * @param codexDelegate 既有 Codex 运行时委托
     * @param cliProperties CLI 配置属性
     * @param envProperties 环境约束配置
     * @param gitEnvCustomizer Git 身份环境注入器
     * @param antigravityDialect Antigravity CLI 方言
     */
    @Autowired
    public RoutingLegacyAgentGateway(CliAgentRuntime codexDelegate,
                                     AgentCliProperties cliProperties,
                                     EnvProperties envProperties,
                                     GitProcessEnvCustomizer gitEnvCustomizer,
                                     AntigravityCliDialect antigravityDialect) {
        this.codexDelegate = Objects.requireNonNull(codexDelegate, "codexDelegate");
        this.cliProperties = Objects.requireNonNull(cliProperties, "cliProperties");
        this.envProperties = Objects.requireNonNull(envProperties, "envProperties");
        this.gitEnvCustomizer = Objects.requireNonNull(gitEnvCustomizer, "gitEnvCustomizer");
        this.antigravityDialect = Objects.requireNonNull(antigravityDialect, "antigravityDialect");
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "antigravity-legacy-watchdog");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.setRemoveOnCancelPolicy(true);
        this.watchdogScheduler = scheduler;
    }

    @Override
    public HistoryDeliveryMode historyDeliveryMode(AgentType type) {
        if (type == AgentType.ANTIGRAVITY) {
            return HistoryDeliveryMode.PROMPT_PREFIX;
        }
        return codexDelegate.historyDeliveryMode(type);
    }

    @Override
    public void runStream(AgentType type, String workingDir, String userMessage,
                          String sessionId, String resumeId, String env,
                          long timeoutSeconds, Consumer<String> onChunk,
                          IntConsumer onExit, String userId,
                          Map<String, String> extraEnv)
            throws IOException, InterruptedException {
        if (type != AgentType.ANTIGRAVITY) {
            codexDelegate.runStream(type, workingDir, userMessage, sessionId, resumeId,
                    env, timeoutSeconds, onChunk, onExit, userId, extraEnv);
            return;
        }
        runStreamWithResult(type, workingDir, userMessage, sessionId, resumeId,
                env, timeoutSeconds, onChunk, result -> onExit.accept(result.getExitCode()),
                userId, extraEnv);
    }

    @Override
    public void runStreamWithResult(AgentType type, String workingDir, String userMessage,
                                    String sessionId, String resumeId, String env,
                                    long timeoutSeconds, Consumer<String> onChunk,
                                    Consumer<AgentStreamResult> onExit, String userId,
                                    Map<String, String> extraEnv)
            throws IOException, InterruptedException {
        if (type != AgentType.ANTIGRAVITY) {
            codexDelegate.runStreamWithResult(type, workingDir, userMessage, sessionId, resumeId,
                    env, timeoutSeconds, onChunk, onExit, userId, extraEnv);
            return;
        }
        StreamRequest request = new StreamRequest();
        request.workingDir = workingDir;
        request.userMessage = userMessage;
        request.sessionId = sessionId;
        request.resumeId = resumeId;
        request.env = env;
        request.timeoutSeconds = timeoutSeconds;
        request.onChunk = onChunk;
        request.onExit = onExit;
        request.userId = userId;
        request.extraEnv = extraEnv;
        executeAntigravity(request);
    }

    @Override
    public void stopStream(String sessionId) {
        if (sessionId != null) {
            Process active = activeAntigravityProcesses.remove(sessionId);
            if (active != null) {
                AgentProcessKernel.terminateProcessTree(active);
            }
        }
        codexDelegate.stopStream(sessionId);
    }

    @Override
    public String extractResumeId(AgentType type, String stdoutLine) {
        if (type == AgentType.ANTIGRAVITY) {
            return antigravityDialect.extractResumeId(stdoutLine);
        }
        return codexDelegate.extractResumeId(type, stdoutLine);
    }

    @Override
    public List<String> normalizeChunk(AgentType type, String stdoutLine) {
        if (type == AgentType.ANTIGRAVITY) {
            return antigravityDialect.normalizeChunk(stdoutLine);
        }
        return codexDelegate.normalizeChunk(type, stdoutLine);
    }

    /** 关闭运行中进程与超时调度线程。 */
    @PreDestroy
    public void close() {
        for (Process process : activeAntigravityProcesses.values()) {
            AgentProcessKernel.terminateProcessTree(process);
        }
        activeAntigravityProcesses.clear();
        watchdogScheduler.shutdownNow();
    }

    private void executeAntigravity(StreamRequest req) throws IOException, InterruptedException {
        AgentCliProperties.Client client = cliProperties.getAntigravity();
        String composed = composeMessage(req.userMessage, req.env);
        List<String> command = AntigravityExecutableResolver.resolveCommand(
                antigravityDialect.buildCommand(BuildContext.builder()
                        .config(client).userMessage(composed)
                        .resumeId(req.resumeId).workingDir(req.workingDir).build()));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(new File(req.workingDir));
        builder.redirectErrorStream(true);
        Map<String, String> environment = builder.environment();
        environment.clear();
        environment.putAll(sanitizedEnvironment(req.userId, req.extraEnv));
        String sessionKey = req.sessionId == null || req.sessionId.isBlank()
                ? DEFAULT_SESSION_KEY : req.sessionId;
        Process process = builder.start();
        activeAntigravityProcesses.put(sessionKey, process);
        StreamOutcome outcome = new StreamOutcome();
        try (StreamProcessWatchdog watchdog = startWatchdog(client, req.timeoutSeconds, process, outcome)) {
            writeInput(process, composed, client);
            consumeOutput(process, client, req.onChunk, watchdog, outcome);
            int exitCode = awaitProcessExit(process, outcome);
            req.onExit.accept(toStreamResult(exitCode, outcome));
        } finally {
            activeAntigravityProcesses.remove(sessionKey, process);
            AgentProcessKernel.terminateProcessTree(process);
        }
    }

    private StreamProcessWatchdog startWatchdog(AgentCliProperties.Client client, long timeoutSeconds,
                                                Process process, StreamOutcome outcome) {
        boolean hardLimit = timeoutSeconds > 0L;
        Duration idle = hardLimit ? Duration.ZERO : toDuration(client.getStreamIdleTimeoutSeconds());
        Duration absolute = hardLimit
                ? Duration.ofSeconds(timeoutSeconds) : toDuration(client.getStreamMaxRuntimeSeconds());
        StreamProcessWatchdog.TimeoutReason reason = hardLimit
                ? StreamProcessWatchdog.TimeoutReason.HARD_TIMEOUT
                : StreamProcessWatchdog.TimeoutReason.MAX_RUNTIME;
        return new StreamProcessWatchdog(watchdogScheduler, idle, absolute, reason, fired -> {
            outcome.timeoutReason.compareAndSet(null, fired);
            AgentProcessKernel.terminateProcessTree(process);
        });
    }

    private void writeInput(Process process, String prompt, AgentCliProperties.Client client) throws IOException {
        if (!client.isStdin()) {
            try {
                process.getOutputStream().close();
            } catch (IOException ignored) {
                // 目标进程已关闭 stdin 时忽略。
            }
            return;
        }
        String payload = antigravityDialect.formatStdinInput(prompt, client);
        try (OutputStream output = process.getOutputStream()) {
            output.write(payload.getBytes(StandardCharsets.UTF_8));
            if (antigravityDialect.requiresStdinTrailingNewline(client)) {
                output.write('\n');
            }
            output.flush();
        }
    }

    private void consumeOutput(Process process, AgentCliProperties.Client client,
                               Consumer<String> onChunk, StreamProcessWatchdog watchdog,
                               StreamOutcome outcome) throws IOException {
        long maxBytes = client.getMaxOutputBytes() > 0L
                ? client.getMaxOutputBytes() : DEFAULT_MAX_OUTPUT_BYTES;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!handleOutputLine(line, maxBytes, process, new OutputContext(onChunk, watchdog, outcome))) {
                    return;
                }
            }
        }
    }

    private boolean handleOutputLine(String line, long maxBytes, Process process, OutputContext ctx) {
        ctx.watchdog.recordActivity();
        ctx.outcome.observedBytes += line.getBytes(StandardCharsets.UTF_8).length + 1L;
        if (ctx.outcome.observedBytes > maxBytes) {
            emitOutputLimit(ctx.onChunk, ctx.outcome);
            AgentProcessKernel.terminateProcessTree(process);
            return false;
        }
        ctx.onChunk.accept(line);
        if (antigravityDialect.isTurnEnd(line)) {
            ctx.outcome.turnEnded = true;
            return false;
        }
        return true;
    }

    private void emitOutputLimit(Consumer<String> onChunk, StreamOutcome outcome) {
        if (outcome.outputLimited.compareAndSet(false, true)) {
            onChunk.accept(OUTPUT_LIMIT_MARKER);
        }
    }

    private int awaitProcessExit(Process process, StreamOutcome outcome) throws InterruptedException {
        if (outcome.turnEnded) {
            process.waitFor(DRAIN_GRACE_MILLIS, TimeUnit.MILLISECONDS);
        }
        if (!process.waitFor(EXIT_WAIT_SECONDS, TimeUnit.SECONDS)) {
            AgentProcessKernel.terminateProcessTree(process);
            process.waitFor(EXIT_WAIT_SECONDS, TimeUnit.SECONDS);
        }
        if (process.isAlive()) {
            return -1;
        }
        return outcome.turnEnded && outcome.timeoutReason.get() == null && !outcome.outputLimited.get()
                ? 0 : process.exitValue();
    }

    private AgentStreamResult toStreamResult(int exitCode, StreamOutcome outcome) {
        StreamProcessWatchdog.TimeoutReason timeout = outcome.timeoutReason.get();
        if (timeout != null) {
            return AgentStreamResult.terminated(-1, toTerminationReason(timeout));
        }
        if (outcome.outputLimited.get()) {
            return AgentStreamResult.terminated(-1, AgentStreamResult.TerminationReason.OUTPUT_LIMIT);
        }
        return AgentStreamResult.completed(exitCode);
    }

    private AgentStreamResult.TerminationReason toTerminationReason(StreamProcessWatchdog.TimeoutReason reason) {
        if (reason == StreamProcessWatchdog.TimeoutReason.IDLE) {
            return AgentStreamResult.TerminationReason.IDLE_TIMEOUT;
        }
        if (reason == StreamProcessWatchdog.TimeoutReason.HARD_TIMEOUT) {
            return AgentStreamResult.TerminationReason.HARD_TIMEOUT;
        }
        return AgentStreamResult.TerminationReason.MAX_RUNTIME_TIMEOUT;
    }

    private Map<String, String> sanitizedEnvironment(String userId, Map<String, String> extraEnv) {
        Map<String, String> environment = new HashMap<>(System.getenv());
        environmentSanitizer.sanitize(environment);
        gitEnvCustomizer.applyIdentityOnly(environment, userId);
        if (extraEnv != null && !extraEnv.isEmpty()) {
            environment.putAll(extraEnv);
        }
        return environment;
    }

    private String composeMessage(String userMessage, String env) {
        String safeMessage = userMessage == null ? "" : userMessage;
        String envPrefix = resolveEnvPrefix(env);
        if (safeMessage.startsWith("/")) {
            return envPrefix.isEmpty() ? safeMessage : safeMessage + "\n\n" + envPrefix;
        }
        return envPrefix + safeMessage;
    }

    private String resolveEnvPrefix(String env) {
        if (env == null || env.trim().isEmpty()) {
            return "";
        }
        EnvProperties.EnvEntry entry = envProperties.findByKey(env.trim());
        return entry != null && entry.getPrompt() != null ? entry.getPrompt() : "";
    }

    private Duration toDuration(long seconds) {
        return seconds > 0L ? Duration.ofSeconds(seconds) : Duration.ZERO;
    }

    /** 输出消费回调上下文。 @since 2026-12-19 */
    private static final class OutputContext {
        private final Consumer<String> onChunk;
        private final StreamProcessWatchdog watchdog;
        private final StreamOutcome outcome;

        private OutputContext(Consumer<String> onChunk, StreamProcessWatchdog watchdog, StreamOutcome outcome) {
            this.onChunk = onChunk;
            this.watchdog = watchdog;
            this.outcome = outcome;
        }
    }

    /** 单次流式调用参数包。 @since 2026-12-19 */
    private static final class StreamRequest {
        private String workingDir;
        private String userMessage;
        private String sessionId;
        private String resumeId;
        private String env;
        private long timeoutSeconds;
        private Consumer<String> onChunk;
        private Consumer<AgentStreamResult> onExit;
        private String userId;
        private Map<String, String> extraEnv;
    }

    /** 单次流式执行结果状态。 @since 2026-12-19 */
    private static final class StreamOutcome {
        private final AtomicReference<StreamProcessWatchdog.TimeoutReason> timeoutReason = new AtomicReference<>();
        private final AtomicBoolean outputLimited = new AtomicBoolean();
        private long observedBytes;
        private boolean turnEnded;
    }
}
