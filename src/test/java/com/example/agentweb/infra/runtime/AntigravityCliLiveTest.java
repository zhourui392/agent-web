package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.agentrun.StreamOutputExtractor;
import com.example.agentweb.app.agentrun.port.AgentStreamResult;
import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.ExecutionIdentity;
import com.example.agentweb.app.runtime.port.HistoryDelivery;
import com.example.agentweb.app.runtime.port.PromptPayload;
import com.example.agentweb.app.runtime.port.RuntimeEvent;
import com.example.agentweb.app.runtime.port.RuntimeEventSink;
import com.example.agentweb.app.runtime.port.RuntimeEventType;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeLimits;
import com.example.agentweb.app.runtime.port.RuntimeSelection;
import com.example.agentweb.app.runtime.port.RuntimeSemanticEvent;
import com.example.agentweb.app.runtime.port.RuntimeState;
import com.example.agentweb.app.runtime.port.RuntimeTerminationReason;
import com.example.agentweb.app.runtime.port.RuntimeVersionPolicy;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.config.EnvProperties;
import com.example.agentweb.config.cli.AgentCliProperties;
import com.example.agentweb.domain.capability.CapabilityArtifactRegistry;
import com.example.agentweb.domain.capability.CommandDefinition;
import com.example.agentweb.domain.capability.McpServerDefinition;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.capability.SkillPackage;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.infra.agentrun.CliAgentRuntime;
import com.example.agentweb.infra.agentrun.RoutingLegacyAgentGateway;
import com.example.agentweb.infra.cli.AgentCliInvokerImpl;
import com.example.agentweb.infra.cli.AntigravityCliDialect;
import com.example.agentweb.infra.git.GitProcessEnvCustomizer;
import com.example.agentweb.support.RealTempDir;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 真实本机登录态 {@code agy} CLI 在线集成测试（默认排除，需显式开启 {@code live} 分组执行）。
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Tag("live")
class AntigravityCliLiveTest {

    private static final long WAIT_SECONDS = 90L;
    private static final long MAX_OUTPUT_BYTES = 10L * 1024L * 1024L;

    @RealTempDir
    Path tempDir;

    private final List<CliDialectProcessRunner> runners = new ArrayList<CliDialectProcessRunner>();
    private final List<RoutingLegacyAgentGateway> gateways = new ArrayList<RoutingLegacyAgentGateway>();
    private final List<ExecutorService> executors = new ArrayList<ExecutorService>();

    @AfterEach
    void tearDown() {
        for (CliDialectProcessRunner runner : runners) {
            runner.close();
        }
        for (RoutingLegacyAgentGateway gateway : gateways) {
            gateway.close();
        }
        for (ExecutorService executor : executors) {
            executor.shutdownNow();
        }
    }

    @Test
    void cliDialectProcessRunner_shouldRunRealAgyWithToolAndSanitizedEnv() throws Exception {
        Path workingDir = Path.of(System.getProperty("user.dir")).toRealPath();
        AgentCliProperties.Client client = defaultAntigravityClient();
        CliDialectProcessRunner runner = newRunner();
        String prompt = "Use read_file to read only line 1 of pom.xml, then reply with "
                + "LIVE_RUNTIME_OK and the first line. Do not modify any files.";
        AgentExecutionPlan plan = buildPlan("live-agy-runtime-1", workingDir, prompt);
        LiveEvents events = new LiveEvents();

        RuntimeHandle handle = runner.start(plan, events, new AntigravityCliDialect(), client, null);
        events.awaitTerminal();

        assertEquals(RuntimeState.TERMINATED, runner.observe(handle).getState());
        assertEquals(RuntimeTerminationReason.COMPLETED,
                runner.observe(handle).termination().orElseThrow(AssertionError::new).getReason());
        assertEquals(0, runner.observe(handle).termination().orElseThrow(AssertionError::new).getExitCode());
        assertTrue(events.hasEventType(RuntimeEventType.STARTED));
        assertTrue(events.hasTerminatedContaining("completed"));
        assertTrue(events.hasToolSemantic("read_file"),
                "expected read_file semantic event, got: " + events.semanticSummary());
        assertTrue(events.combinedAssistantText().contains("LIVE_RUNTIME_OK"),
                "expected LIVE_RUNTIME_OK, got: " + events.combinedAssistantText());
    }

    @Test
    void routingLegacyAgentGateway_shouldStreamAndCaptureConversationIdFromRealAgy() throws Exception {
        Path workingDir = Path.of(System.getProperty("user.dir")).toRealPath();
        AgentCliProperties props = new AgentCliProperties();
        props.getAntigravity().setExec("agy");
        props.getAntigravity().setStdin(true);
        RoutingLegacyAgentGateway gateway = new RoutingLegacyAgentGateway(
                mock(CliAgentRuntime.class), props, new EnvProperties(),
                mock(GitProcessEnvCustomizer.class), new AntigravityCliDialect());
        gateways.add(gateway);

        List<String> lines = new ArrayList<String>();
        AtomicReference<AgentStreamResult> resultRef = new AtomicReference<AgentStreamResult>();
        gateway.runStreamWithResult(
                AgentType.ANTIGRAVITY,
                workingDir.toString(),
                "Reply with exactly: LIVE_GATEWAY_OK. Do not call any tools.",
                "live-sess-1",
                null,
                null,
                60L,
                lines::add,
                resultRef::set,
                null,
                Collections.emptyMap());

        AgentStreamResult result = resultRef.get();
        assertNotNull(result);
        assertEquals(0, result.getExitCode());
        assertTrue(result.isCompletedNormally());
        String conversationId = null;
        StringBuilder normalized = new StringBuilder();
        for (String line : lines) {
            if (conversationId == null) {
                conversationId = gateway.extractResumeId(AgentType.ANTIGRAVITY, line);
            }
            for (String event : gateway.normalizeChunk(AgentType.ANTIGRAVITY, line)) {
                normalized.append(event).append('\n');
            }
        }
        assertTrue(conversationId != null && !conversationId.trim().isEmpty(),
                "expected non-empty conversation_id");
        String plainText = new StreamOutputExtractor().extractPlainText(normalized.toString());
        assertTrue(plainText.contains("LIVE_GATEWAY_OK"),
                "expected LIVE_GATEWAY_OK, got: " + plainText);
    }

    @Test
    void agentCliInvoker_shouldReturnPlainTextFromRealAgy() throws Exception {
        Path workingDir = Path.of(System.getProperty("user.dir")).toRealPath();
        AgentCliProperties props = new AgentCliProperties();
        props.getAntigravity().setExec("agy");
        props.getAntigravity().setStdin(true);
        AgentCliInvokerImpl invoker = new AgentCliInvokerImpl(
                Collections.singletonList(new AntigravityCliDialect()),
                props,
                new StreamOutputExtractor());

        String output = invoker.invokeSync(
                AgentType.ANTIGRAVITY,
                workingDir.toString(),
                "Reply with exactly: LIVE_INVOKER_OK. Do not call any tools.",
                60L);

        assertTrue(output.contains("LIVE_INVOKER_OK"),
                "expected LIVE_INVOKER_OK, got: " + output);
    }

    private AgentCliProperties.Client defaultAntigravityClient() {
        AgentCliProperties.Client client = new AgentCliProperties.Client();
        client.setExec("agy");
        client.setArgs(Collections.emptyList());
        client.setStdin(true);
        return client;
    }

    private CliDialectProcessRunner newRunner() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executors.add(executor);
        RuntimeCapabilityMaterializer capabilities = new RuntimeCapabilityMaterializer(
                Collections::emptyList, Collections::emptyList,
                ref -> new char[0], unusedRegistry());
        CliDialectProcessRunner runner = new CliDialectProcessRunner(
                new RuntimeWorkspaceMaterializer(tempDir.toRealPath().resolve("runtime-live")),
                capabilities,
                new RuntimeEventDecoder(new RuntimeOutputRedactor()),
                new RuntimeProcessRegistry(),
                executor);
        runners.add(runner);
        return runner;
    }

    private AgentExecutionPlan buildPlan(String executionId, Path workingDir, String prompt) {
        String root = workingDir.toString();
        ResolvedCapabilityBinding binding = ResolvedCapabilityBinding.resolve(
                "policy@1", "default", "1.0.0", CanonicalHashing.sha256("live-profile"),
                Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), "antigravity");
        return new AgentExecutionPlan(
                new ExecutionIdentity(executionId, "live-owner", "chat:live-1"),
                new RuntimeSelection(AgentType.ANTIGRAVITY, RuntimeVersionPolicy.configured()),
                new PromptPayload(prompt, CanonicalHashing.sha256(prompt), HistoryDelivery.PROMPT_PREFIX),
                new WorkspaceLayout(root, Collections.singletonList(root),
                        Collections.singletonList(root), SandboxMode.WORKSPACE_WRITE),
                binding,
                new RuntimeLimits(Duration.ofSeconds(WAIT_SECONDS), MAX_OUTPUT_BYTES));
    }

    private CapabilityArtifactRegistry unusedRegistry() {
        return new CapabilityArtifactRegistry() {
            @Override
            public void archiveCommand(CommandDefinition d) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void archiveSkill(SkillPackage s) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void archiveMcpServer(McpServerDefinition m) {
                throw new UnsupportedOperationException();
            }

            @Override
            public CommandDefinition requireCommand(String id, String version, String hash) {
                throw new UnsupportedOperationException();
            }

            @Override
            public SkillPackage requireSkill(String id, String version, String hash) {
                throw new UnsupportedOperationException();
            }

            @Override
            public McpServerDefinition requireMcpServer(String id, String version, String hash) {
                throw new UnsupportedOperationException();
            }
        };
    }

    /** 线程安全的实时事件收集器。 @since 2026-12-19 */
    private static final class LiveEvents implements RuntimeEventSink {

        private final List<RuntimeEvent> events = new CopyOnWriteArrayList<RuntimeEvent>();
        private final CountDownLatch terminal = new CountDownLatch(1);

        @Override
        public void onEvent(RuntimeEvent event) {
            events.add(event);
            if (event.getType() == RuntimeEventType.TERMINATED) {
                terminal.countDown();
            }
        }

        private void awaitTerminal() throws InterruptedException {
            assertTrue(terminal.await(WAIT_SECONDS, TimeUnit.SECONDS),
                    "timed out waiting for live agy terminal event");
        }

        private boolean hasEventType(RuntimeEventType type) {
            for (RuntimeEvent event : events) {
                if (event.getType() == type) {
                    return true;
                }
            }
            return false;
        }

        private boolean hasTerminatedContaining(String needle) {
            for (RuntimeEvent event : events) {
                if (event.getType() == RuntimeEventType.TERMINATED
                        && event.getSafePayload() != null
                        && event.getSafePayload().contains(needle)) {
                    return true;
                }
            }
            return false;
        }

        private boolean hasToolSemantic(String toolName) {
            for (RuntimeEvent event : events) {
                for (RuntimeSemanticEvent semantic : event.getSemanticEvents()) {
                    if (("tool_started".equals(semantic.getEventType())
                            || "tool_finished".equals(semantic.getEventType()))
                            && toolName.equals(semantic.getData().get("tool"))) {
                        return true;
                    }
                }
            }
            return false;
        }

        private String semanticSummary() {
            List<String> summary = new ArrayList<String>();
            for (RuntimeEvent event : events) {
                for (RuntimeSemanticEvent semantic : event.getSemanticEvents()) {
                    summary.add(semantic.getEventType() + ":" + semantic.getData());
                }
            }
            return summary.toString();
        }

        private String combinedAssistantText() {
            StringBuilder text = new StringBuilder();
            for (RuntimeEvent event : events) {
                if (event.getNormalizedAssistantText() != null) {
                    text.append(event.getNormalizedAssistantText());
                }
                for (RuntimeSemanticEvent semantic : event.getSemanticEvents()) {
                    if ("agent_chunk".equals(semantic.getEventType())) {
                        text.append(Objects.toString(semantic.getData().get("content"), ""));
                    }
                }
            }
            return text.toString();
        }
    }
}
