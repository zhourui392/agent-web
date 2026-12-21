package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.RuntimeEvent;
import com.example.agentweb.app.runtime.port.RuntimeEventSink;
import com.example.agentweb.app.runtime.port.RuntimeEventType;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeObservation;
import com.example.agentweb.app.runtime.port.RuntimeState;
import com.example.agentweb.app.runtime.port.RuntimeTerminationReason;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.runtime.port.WorkflowMcpBinding;
import com.example.agentweb.config.cli.AgentCliProperties;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import com.example.agentweb.infra.cli.AntigravityExecutableResolver;
import com.example.agentweb.infra.cli.BuildContext;
import com.example.agentweb.infra.cli.CliDialect;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 面向非 Codex {@link CliDialect} 的通用异步进程运行器，复用公共工作区物化、能力物化、
 * 事件解码与进程注册表，不修改既有 {@link AgentProcessKernel}。
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
public class CliDialectProcessRunner {

    private static final long MONITOR_INTERVAL_MILLIS = 20L;
    private static final long DRAIN_GRACE_MILLIS = 200L;
    private static final long EXIT_WAIT_SECONDS = 1L;

    private final RuntimeWorkspaceMaterializer workspaceMaterializer;
    private final RuntimeCapabilityMaterializer capabilityMaterializer;
    private final RuntimeEventDecoder eventDecoder;
    private final RuntimeProcessRegistry processRegistry;
    private final Executor monitorExecutor;
    private final RuntimeCleanup cleanup = new RuntimeCleanup();
    private final ProcessEnvironmentSanitizer environmentSanitizer = new ProcessEnvironmentSanitizer();
    private final AntigravityCapabilityStager capabilityStager = new AntigravityCapabilityStager();
    private final ConcurrentMap<String, RunContext> contexts = new ConcurrentHashMap<>();

    /**
     * 构造通用方言进程运行器。
     * @param workspaceMaterializer 工作区物化器
     * @param capabilityMaterializer 能力物化器
     * @param eventDecoder 公共事件解码器
     * @param processRegistry 进程句柄注册表
     * @param monitorExecutor stdout 监控线程池
     */
    @Autowired
    public CliDialectProcessRunner(RuntimeWorkspaceMaterializer workspaceMaterializer,
                                   RuntimeCapabilityMaterializer capabilityMaterializer,
                                   RuntimeEventDecoder eventDecoder,
                                   RuntimeProcessRegistry processRegistry,
                                   @Qualifier("commonRuntimeMonitorExecutor") Executor monitorExecutor) {
        this.workspaceMaterializer = Objects.requireNonNull(workspaceMaterializer, "workspaceMaterializer");
        this.capabilityMaterializer = Objects.requireNonNull(capabilityMaterializer, "capabilityMaterializer");
        this.eventDecoder = Objects.requireNonNull(eventDecoder, "eventDecoder");
        this.processRegistry = Objects.requireNonNull(processRegistry, "processRegistry");
        this.monitorExecutor = Objects.requireNonNull(monitorExecutor, "monitorExecutor");
    }

    /**
     * 按选定 {@link CliDialect} 异步启动子进程并开始监控其 NDJSON 输出流。
     * @param plan 不可变执行计划
     * @param sink 事件回调接收器
     * @param dialect CLI 方言
     * @param client CLI 配置项
     * @param apiKey 可选 Profile 显式 API Key（仅注入子进程环境）
     * @return 已注册的运行时句柄
     */
    public RuntimeHandle start(AgentExecutionPlan plan, RuntimeEventSink sink,
                               CliDialect dialect, AgentCliProperties.Client client, String apiKey) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(sink, "sink");
        Objects.requireNonNull(dialect, "dialect");
        Objects.requireNonNull(client, "client");
        LaunchState state = new LaunchState();
        WorkflowMcpBinding workflowBinding = plan.getSubAgentBinding() == null
                ? plan.getWorkflowMcpBinding() : null;
        try {
            state.workspace = workspaceMaterializer.materialize(plan);
            state.capabilities = capabilityMaterializer.materialize(plan, state.workspace);
            AntigravityCapabilityStager.StagedCapabilities staged =
                    capabilityStager.stage(state.workspace, state.capabilities, workflowBinding);
            String instructions = plan.getSubAgentBinding() == null ? null : plan.getSubAgentBinding().getDeveloperInstructions();
            String prompt = staged.prependTo(plan.getPromptPayload().getFinalPrompt(), instructions);
            List<String> command = AntigravityExecutableResolver.resolveCommand(
                    buildCommand(new CommandSpec(plan, dialect, client, apiKey, prompt), state, staged,
                            workflowBinding != null));
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.directory(state.workspace.getPrimaryRepositoryRoot().toFile());
            builder.redirectErrorStream(true);
            state.environment = builder.environment();
            if (plan.getSubAgentBinding() != null) {
                environmentSanitizer.sanitizeForLocalSubAgent(state.environment, plan.getRuntimeSelection().getAgentType());
            } else {
                environmentSanitizer.sanitize(state.environment);
            }
            applySecrets(state.environment, state.capabilities, dialect, apiKey, plan.getRuntimeSelection().getEndpoint());
            state.process = builder.start();
            clearSecrets(state.environment, state.capabilities, dialect);
            state.handle = processRegistry.register(plan.getExecutionIdentity().getExecutionId(), state.process);
            RunContext context = new RunContext(plan, sink, dialect, state);
            if (contexts.putIfAbsent(state.handle.getHandleId(), context) != null) {
                throw new IllegalStateException("runtime handle context is already active");
            }
            writeFormattedInput(state.process, prompt, dialect, client);
            context.emit(RuntimeEventType.STARTED, "runtime started");
            monitorExecutor.execute(() -> monitor(context));
            return state.handle;
        } catch (Exception ex) {
            cleanupFailedLaunch(state, dialect);
            throw new IllegalStateException("Agent process could not be started", ex);
        } finally {
            if (workflowBinding != null) {
                workflowBinding.clearToken();
            }
        }
    }

    /**
     * 请求停止指定句柄对应的子进程树。
     * @param handle 目标运行时句柄
     */
    public void requestStop(RuntimeHandle handle) {
        if (handle == null) {
            return;
        }
        RuntimeObservation observation = processRegistry.observe(handle);
        if (observation.getState() == RuntimeState.NOT_FOUND || observation.getState() == RuntimeState.TERMINATED) {
            return;
        }
        RunContext context = contexts.get(handle.getHandleId());
        if (context == null) {
            processRegistry.markStopRequested(handle);
        } else {
            context.markStopRequested(processRegistry);
        }
        processRegistry.process(handle).ifPresent(AgentProcessKernel::terminateProcessTree);
    }

    /**
     * 查询指定句柄的当前观察状态。
     * @param handle 目标运行时句柄
     * @return 运行观察结果
     */
    public RuntimeObservation observe(RuntimeHandle handle) {
        return processRegistry.observe(handle);
    }

    /** 关闭运行器并终止其持有的全部活动子进程。 */
    @PreDestroy
    public void close() {
        for (RunContext context : contexts.values()) {
            requestStop(context.handle);
        }
    }

    private List<String> buildCommand(CommandSpec spec, LaunchState state,
                                      AntigravityCapabilityStager.StagedCapabilities staged,
                                      boolean workflowMcpEnabled) {
        SandboxMode sandboxMode = spec.plan.getWorkspaceLayout().getSandboxMode();
        List<String> dirs = additionalDirs(state.workspace, sandboxMode);
        if (staged.getAdditionalDir() != null) {
            dirs.add(staged.getAdditionalDir());
        }
        return spec.dialect.buildCommand(BuildContext.builder()
                .config(spec.client).userMessage(spec.prompt).resumeId(spec.plan.getResumeId())
                .workingDir(state.workspace.getPrimaryRepositoryRoot().toString()).additionalDirs(dirs)
                .sandboxMode(sandboxMode).model(spec.plan.getRuntimeSelection().getModel())
                .endpoint(spec.plan.getRuntimeSelection().getEndpoint())
                .reasoningEffort(spec.plan.getRuntimeSelection().getReasoningEffort())
                .explicitApiKey(spec.apiKey != null && !spec.apiKey.isBlank())
                .workflowMcpEnabled(workflowMcpEnabled)
                .sandboxBypassOverride(spec.plan.getSubAgentBinding() != null
                        && spec.plan.getSubAgentBinding().getWorkspaceAccess() == SubAgentWorkspaceAccess.INHERIT_YOLO)
                .build());
    }

    private List<String> additionalDirs(RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace,
                                        SandboxMode sandboxMode) {
        List<Path> source = sandboxMode == SandboxMode.WORKSPACE_WRITE
                ? workspace.getWritableRoots() : workspace.getReadableRoots();
        List<String> result = new ArrayList<>();
        for (Path root : source) {
            if (!root.equals(workspace.getPrimaryRepositoryRoot())) {
                result.add(root.toString());
            }
        }
        return result;
    }

    private void applySecrets(Map<String, String> env, RuntimeCapabilityMaterialization caps,
                              CliDialect dialect, String apiKey, String endpoint) {
        if (apiKey != null && !apiKey.isBlank() && dialect.credentialEnvironmentVariable() != null) {
            env.put(dialect.credentialEnvironmentVariable(), apiKey);
        }
        if (endpoint != null && dialect.endpointEnvironmentVariable() != null) {
            env.put(dialect.endpointEnvironmentVariable(), endpoint);
        }
        caps.applySecretEnvironment(env);
    }

    private void clearSecrets(Map<String, String> env, RuntimeCapabilityMaterialization caps, CliDialect dialect) {
        if (caps != null) { caps.clearSecretEnvironment(env); }
        if (env == null) { return; }
        if (dialect.credentialEnvironmentVariable() != null) { env.remove(dialect.credentialEnvironmentVariable()); }
        if (dialect.endpointEnvironmentVariable() != null) { env.remove(dialect.endpointEnvironmentVariable()); }
    }

    private void writeFormattedInput(Process process, String prompt, CliDialect dialect,
                                     AgentCliProperties.Client client) throws IOException {
        if (!client.isStdin()) {
            try {
                process.getOutputStream().close();
            } catch (IOException ignored) {
                // 目标进程已关闭 stdin 时忽略。
            }
            return;
        }
        String payload = dialect.formatStdinInput(prompt, client);
        try (OutputStream output = process.getOutputStream()) {
            output.write(payload.getBytes(StandardCharsets.UTF_8));
            if (dialect.requiresStdinTrailingNewline(client)) {
                output.write('\n');
            }
            output.flush();
        }
    }

    private void cleanupFailedLaunch(LaunchState state, CliDialect dialect) {
        clearSecrets(state.environment, state.capabilities, dialect);
        AgentProcessKernel.terminateProcessTree(state.process);
        if (state.handle != null) {
            try {
                processRegistry.markTerminated(state.handle, exitCode(state.process), RuntimeTerminationReason.START_FAILURE);
            } catch (RuntimeException ignored) {
                // 启动失败仍继续释放注册表与临时目录。
            }
            processRegistry.releaseProcess(state.handle);
            contexts.remove(state.handle.getHandleId());
        }
        if (state.capabilities != null) {
            state.capabilities.close();
        }
        cleanup.cleanup(state.workspace == null ? null : state.workspace.getExecutionRoot());
    }

    private void monitor(RunContext context) {
        Outcome outcome = new Outcome();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(context.process.getInputStream(), StandardCharsets.UTF_8))) {
            readWhileAlive(context, reader, outcome);
            drainRemaining(context, reader, outcome);
            outcome.exitCode = waitForExit(context.process);
            resolveTerminationReason(context, outcome);
            if (outcome.reason == RuntimeTerminationReason.COMPLETED) {
                outcome.exitCode = 0;
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            handleMonitorError(context, outcome);
        } catch (IOException | RuntimeException ex) {
            handleMonitorError(context, outcome);
        } finally {
            completeRun(context, outcome);
        }
    }

    private void handleMonitorError(RunContext context, Outcome outcome) {
        outcome.reason = processRegistry.observe(context.handle).getState() == RuntimeState.STOP_REQUESTED
                ? RuntimeTerminationReason.REQUESTED_STOP : RuntimeTerminationReason.PROCESS_FAILURE;
        AgentProcessKernel.terminateProcessTree(context.process);
        outcome.exitCode = waitForExitQuietly(context.process);
    }

    private void readWhileAlive(RunContext context, BufferedReader reader, Outcome outcome)
            throws IOException, InterruptedException {
        while (context.process.isAlive() && outcome.reason == null) {
            readReadyLines(context, reader, outcome);
            if (outcome.reason == null) {
                outcome.reason = technicalStopReason(context);
            }
            if (outcome.reason != null) {
                AgentProcessKernel.terminateProcessTree(context.process);
                break;
            }
            Thread.sleep(MONITOR_INTERVAL_MILLIS);
        }
    }

    private void drainRemaining(RunContext context, BufferedReader reader, Outcome outcome)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DRAIN_GRACE_MILLIS);
        while (outcome.reason == null && System.nanoTime() < deadline) {
            if (!readReadyLines(context, reader, outcome) && outcome.reason == null) {
                Thread.sleep(MONITOR_INTERVAL_MILLIS);
            }
        }
    }

    private boolean readReadyLines(RunContext context, BufferedReader reader, Outcome outcome) throws IOException {
        boolean consumed = false;
        while (reader.ready() && outcome.reason == null) {
            String line = reader.readLine();
            if (line == null) {
                break;
            }
            consumed = true;
            consumeLine(context, line, outcome);
        }
        return consumed;
    }

    private void consumeLine(RunContext context, String line, Outcome outcome) {
        long bytes = line.getBytes(StandardCharsets.UTF_8).length + 1L;
        processRegistry.addOutputBytes(context.handle, bytes);
        if (processRegistry.observe(context.handle).getObservedOutputBytes()
                > context.plan.getRuntimeLimits().getMaxOutputBytes()) {
            outcome.reason = RuntimeTerminationReason.OUTPUT_LIMIT;
            return;
        }
        RuntimeEventDecoder.DecodedEvent decoded = context.decodeAndEmit(eventDecoder, line);
        if (decoded.isTurnFailed()) {
            outcome.turnFailed = true;
        }
        if (context.dialect.isTurnEnd(line)) {
            outcome.reason = decoded.isTurnFailed()
                    ? RuntimeTerminationReason.PROCESS_FAILURE : RuntimeTerminationReason.COMPLETED;
        }
    }

    private void resolveTerminationReason(RunContext context, Outcome outcome) {
        if (outcome.reason != null) {
            return;
        }
        if (processRegistry.observe(context.handle).getState() == RuntimeState.STOP_REQUESTED) {
            outcome.reason = RuntimeTerminationReason.REQUESTED_STOP;
        } else if (outcome.turnFailed || outcome.exitCode != 0) {
            outcome.reason = RuntimeTerminationReason.PROCESS_FAILURE;
        } else {
            outcome.reason = RuntimeTerminationReason.COMPLETED;
        }
    }

    private RuntimeTerminationReason technicalStopReason(RunContext context) {
        if (processRegistry.observe(context.handle).getState() == RuntimeState.STOP_REQUESTED) {
            return RuntimeTerminationReason.REQUESTED_STOP;
        }
        long elapsed = System.nanoTime() - context.startedNanos;
        return elapsed >= context.plan.getRuntimeLimits().getTimeout().toNanos()
                ? RuntimeTerminationReason.TIMEOUT : null;
    }

    private void completeRun(RunContext context, Outcome outcome) {
        RuntimeTerminationReason finalReason = outcome.reason == null
                ? RuntimeTerminationReason.PROCESS_FAILURE : outcome.reason;
        context.toolTiming.clear();
        eventDecoder.releaseExecution(context.handle.getExecutionId());
        context.capabilities.close();
        RuntimeCleanup.CleanupResult cleanupResult = cleanup.cleanup(context.workspace.getExecutionRoot());
        processRegistry.markTerminated(context.handle, outcome.exitCode, finalReason);
        processRegistry.releaseProcess(context.handle);
        contexts.remove(context.handle.getHandleId(), context);
        context.emitSafely(RuntimeEventType.TERMINATED, "runtime terminated: "
                + finalReason.name().toLowerCase() + "; cleanup=" + (cleanupResult.isSuccessful() ? "successful" : "failed"));
    }

    private int waitForExit(Process process) throws InterruptedException {
        if (!process.waitFor(EXIT_WAIT_SECONDS, TimeUnit.SECONDS)) {
            AgentProcessKernel.terminateProcessTree(process);
            process.waitFor(EXIT_WAIT_SECONDS, TimeUnit.SECONDS);
        }
        return exitCode(process);
    }

    private int waitForExitQuietly(Process process) {
        try {
            return waitForExit(process);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    private int exitCode(Process process) {
        if (process == null || process.isAlive()) { return -1; }
        try { return process.exitValue(); } catch (IllegalThreadStateException ex) { return -1; }
    }

    /** 命令拼装参数包。 @since 2026-12-19 */
    private static final class CommandSpec {
        private final AgentExecutionPlan plan;
        private final CliDialect dialect;
        private final AgentCliProperties.Client client;
        private final String apiKey;
        private final String prompt;

        private CommandSpec(AgentExecutionPlan plan, CliDialect dialect,
                            AgentCliProperties.Client client, String apiKey, String prompt) {
            this.plan = plan;
            this.dialect = dialect;
            this.client = client;
            this.apiKey = apiKey;
            this.prompt = prompt;
        }
    }

    /** 启动阶段临时资源持有者。 @since 2026-12-19 */
    private static final class LaunchState {
        private RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace;
        private RuntimeCapabilityMaterialization capabilities;
        private Map<String, String> environment;
        private Process process;
        private RuntimeHandle handle;
    }

    /** 监控循环终态汇总。 @since 2026-12-19 */
    private static final class Outcome {
        private RuntimeTerminationReason reason;
        private boolean turnFailed;
        private int exitCode = -1;
    }

    /** 单个活动子进程的执行上下文。 @since 2026-12-19 */
    private static final class RunContext {
        private final AgentExecutionPlan plan;
        private final RuntimeEventSink sink;
        private final CliDialect dialect;
        private final RuntimeHandle handle;
        private final Process process;
        private final RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace;
        private final RuntimeCapabilityMaterialization capabilities;
        private final long startedNanos;
        private final RuntimeToolTimingTracker toolTiming;
        private final AtomicLong sequence = new AtomicLong();
        private final AtomicBoolean stopEventEmitted = new AtomicBoolean();

        private RunContext(AgentExecutionPlan plan, RuntimeEventSink sink, CliDialect dialect, LaunchState state) {
            this.plan = plan;
            this.sink = sink;
            this.dialect = dialect;
            this.handle = state.handle;
            this.process = state.process;
            this.workspace = state.workspace;
            this.capabilities = state.capabilities;
            this.startedNanos = System.nanoTime();
            this.toolTiming = new RuntimeToolTimingTracker(handle.getExecutionId(), System::nanoTime);
        }

        private synchronized void emit(RuntimeEventType type, String payload) {
            sink.onEvent(new RuntimeEvent(handle.getExecutionId(), sequence.incrementAndGet(), type, payload));
        }

        private void emitSafely(RuntimeEventType type, String payload) {
            try {
                emit(type, payload);
            } catch (RuntimeException ignored) {
                // Sink 失败不能阻断进程树终止、注册表终态或临时目录清理。
            }
        }

        private synchronized void markStopRequested(RuntimeProcessRegistry registry) {
            registry.markStopRequested(handle);
            if (stopEventEmitted.compareAndSet(false, true)) {
                emitSafely(RuntimeEventType.STOP_REQUESTED, "runtime stop requested");
            }
        }

        private synchronized RuntimeEventDecoder.DecodedEvent decodeAndEmit(RuntimeEventDecoder decoder, String line) {
            RuntimeEventDecoder.DecodedEvent decoded = decoder.decode(
                    handle.getExecutionId(), sequence.incrementAndGet(), line,
                    capabilities, plan.getWorkspaceLayout(), dialect);
            if (decoded.getEvent() != null) {
                sink.onEvent(toolTiming.enhance(decoded.getEvent()));
            }
            return decoded;
        }
    }
}
