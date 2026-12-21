package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.RuntimeEvent;
import com.example.agentweb.app.runtime.port.RuntimeEventSink;
import com.example.agentweb.app.runtime.port.RuntimeEventType;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeSemanticEvent;
import com.example.agentweb.app.runtime.port.RuntimeSelection;
import com.example.agentweb.app.runtime.port.RuntimeState;
import com.example.agentweb.app.runtime.port.RuntimeTerminationReason;
import com.example.agentweb.app.runtime.port.SubAgentBinding;
import com.example.agentweb.config.cli.AgentCliProperties;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import com.example.agentweb.infra.cli.AntigravityCliDialect;
import com.example.agentweb.support.RealTempDir;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link CliDialectProcessRunner} 端到端 stub 测试（验证 Antigravity NDJSON 协议、
 * 凭据注入、空白增量与单调序号）。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class CliDialectProcessRunnerTest {

    @RealTempDir
    Path tempDir;

    private final List<CliDialectProcessRunner> runners = new ArrayList<CliDialectProcessRunner>();
    private final List<ExecutorService> executors = new ArrayList<ExecutorService>();

    @AfterEach
    void tearDown() {
        for (CliDialectProcessRunner runner : runners) {
            runner.close();
        }
        for (ExecutorService executor : executors) {
            executor.shutdownNow();
        }
    }

    @Test
    void start_antigravityStub_shouldSendJsonStdinInjectApiKeyAndStreamEvents() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary"));
        Path capturedStdin = tempDir.resolve("stdin.txt");
        Path capturedArgs = tempDir.resolve("args.txt");
        Path script = writeScript("agy-stub.sh", "#!/bin/sh\n"
                + "cat > " + capturedStdin + "\n"
                + "printf '%s\\n' \"$@\" > " + capturedArgs + "\n"
                + "printf '%s\\n' '{\"event\":\"init\",\"conversation_id\":\"conv-99\"}'\n"
                + "printf '%s\\n' '{\"event\":\"step_update\",\"step_update\":{\"step_index\":1,"
                + "\"state\":\"ACTIVE\",\"step_type\":\"tool\",\"tool_name\":\"run_command\","
                + "\"tool_info\":{\"name\":\"run_command\",\"parameters\":{\"CommandLine\":\"pwd\"}}}}'\n"
                + "printf '%s\\n' '{\"event\":\"step_update\",\"step_update\":{\"step_index\":1,"
                + "\"state\":\"DONE\",\"step_type\":\"tool\",\"tool_name\":\"run_command\","
                + "\"duration_seconds\":0.1,\"tool_info\":{\"name\":\"run_command\",\"output\":\"/w\"}}}'\n"
                + "printf '%s\\n' '{\"event\":\"step_update\",\"step_update\":{\"step_index\":2,"
                + "\"state\":\"ACTIVE\",\"step_type\":\"agent_response\",\"text_delta\":\"hi\"}}'\n"
                + "printf '%s\\n' '{\"event\":\"step_update\",\"step_update\":{\"step_index\":2,"
                + "\"state\":\"ACTIVE\",\"step_type\":\"agent_response\",\"text_delta\":\"\\n\"}}'\n"
                + "printf '%s\\n' '{\"event\":\"step_update\",\"step_update\":{\"step_index\":2,"
                + "\"state\":\"DONE\",\"step_type\":\"agent_response\",\"text_delta\":\"done\"}}'\n"
                + "printf '%s\\n' '{\"event\":\"result\",\"result\":{\"conversation_id\":\"conv-99\","
                + "\"status\":\"SUCCESS\",\"response\":\"hi\\ndone\"}}'\n");

        AgentCliProperties.Client client = new AgentCliProperties.Client();
        client.setExec(script.toString());
        RuntimeProcessRegistry registry = new RuntimeProcessRegistry();
        CliDialectProcessRunner runner = newRunner("runtime-agy", registry);
        AgentExecutionPlan plan = RuntimePlanFixtures.readOnly(
                "exec-agy-1", primary, Collections.singletonList(primary));
        Events events = new Events();

        RuntimeHandle handle = runner.start(
                plan, events, new AntigravityCliDialect(), client, "test-gemini-key");

        events.awaitTerminal();
        assertEquals(RuntimeState.TERMINATED, runner.observe(handle).getState());
        assertEquals(RuntimeTerminationReason.COMPLETED,
                runner.observe(handle).termination().orElseThrow(AssertionError::new).getReason());
        String stdinContent = Files.readString(capturedStdin, StandardCharsets.UTF_8);
        assertTrue(stdinContent.contains("\"event\":\"user\""));
        String argsContent = Files.readString(capturedArgs, StandardCharsets.UTF_8);
        assertTrue(argsContent.contains("\"modelProvider\":\"gemini\""));
        assertTrue(argsContent.contains("\"permissions\":{\"allow\":["));
        assertTrue(argsContent.contains("\"read_file(*)\""));
        assertEquals(List.of("hi", "\n", "done"), events.agentChunks());
        assertTrue(events.semanticTypes().contains("tool_started"));
        assertTrue(events.semanticTypes().contains("tool_finished"));
        assertStrictlyIncreasingSequences(events.events);
    }

    @Test
    void start_withStdinDisabledAndEnvCheck_shouldCloseStdinAndSanitizeEnvironment() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-nostdin"));
        Path envDump = tempDir.resolve("env.txt");
        Path script = writeScript("agy-nostdin.sh", "#!/bin/sh\n"
                + "env > " + envDump + "\n"
                + "printf '%s\\n' '{\"event\":\"init\",\"conversation_id\":\"conv-nostdin\"}'\n"
                + "printf '%s\\n' '{\"event\":\"step_update\",\"step_update\":{\"step_index\":1,"
                + "\"step_type\":\"agent_response\",\"text_delta\":\"ok\"}}'\n"
                + "printf '%s\\n' '{\"event\":\"result\",\"result\":{\"conversation_id\":\"conv-nostdin\","
                + "\"status\":\"SUCCESS\",\"response\":\"ok\"}}'\n");

        AgentCliProperties.Client client = new AgentCliProperties.Client();
        client.setExec(script.toString());
        client.setArgs(Collections.emptyList());
        client.setStdin(false);
        CliDialectProcessRunner runner = newRunner("runtime-nostdin", new RuntimeProcessRegistry());
        AgentExecutionPlan plan = RuntimePlanFixtures.readOnly(
                "exec-agy-nostdin", primary, Collections.singletonList(primary));
        Events events = new Events();

        RuntimeHandle handle = runner.start(plan, events, new AntigravityCliDialect(), client, null);
        events.awaitTerminal();

        assertEquals(RuntimeTerminationReason.COMPLETED,
                runner.observe(handle).termination().orElseThrow(AssertionError::new).getReason());
        assertEquals(List.of("ok"), events.agentChunks());
        String dumped = Files.readString(envDump, StandardCharsets.UTF_8);
        assertTrue(dumped.contains("PATH="));
        assertTrue(!dumped.contains("AGENT_AUTH_BOOTSTRAP") && !dumped.contains("FEISHU_APP_SECRET="));
    }

    @Test
    void start_antigravitySubAgent_shouldPrependDeveloperInstructionsStripCodexAndOrchEnvAndApplyYolo()
            throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-agy-sub"));
        Path capturedStdin = tempDir.resolve("agy-sub-stdin.txt");
        Path capturedArgs = tempDir.resolve("agy-sub-args.txt");
        Path envDump = tempDir.resolve("agy-sub-env.txt");
        Path script = writeScript("agy-sub-stub.sh", "#!/bin/sh\n"
                + "cat > " + capturedStdin + "\n"
                + "printf '%s\\n' \"$@\" > " + capturedArgs + "\n"
                + "env > " + envDump + "\n"
                + "printf '%s\\n' '{\"event\":\"init\",\"conversation_id\":\"conv-sub\"}'\n"
                + "printf '%s\\n' '{\"event\":\"step_update\",\"step_update\":{\"step_index\":1,"
                + "\"state\":\"DONE\",\"step_type\":\"agent_response\",\"text_delta\":\"ok\"}}'\n"
                + "printf '%s\\n' '{\"event\":\"result\",\"result\":{\"conversation_id\":\"conv-sub\","
                + "\"status\":\"SUCCESS\",\"response\":\"ok\"}}'\n");
        AgentCliProperties.Client client = new AgentCliProperties.Client();
        client.setExec(script.toString());
        client.setSandboxBypass(false);
        CliDialectProcessRunner runner = newRunner("runtime-agy-sub", new RuntimeProcessRegistry());
        AgentExecutionPlan base = RuntimePlanFixtures.readOnly(
                "exec-agy-sub", primary, Collections.singletonList(primary));
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId("agy-sub")
                .revision(1)
                .configurationHash("a".repeat(64))
                .developerInstructions("Focus on security.")
                .workspaceAccess(SubAgentWorkspaceAccess.INHERIT_YOLO)
                .build();
        RuntimeSelection selection = new RuntimeSelection(
                AgentType.ANTIGRAVITY, base.getRuntimeSelection().getRuntimeVersionPolicy());
        AgentExecutionPlan plan = new AgentExecutionPlan(
                base.getExecutionIdentity(), selection, base.getPromptPayload(),
                base.getWorkspaceLayout(), base.getCapabilityBinding(),
                base.getRuntimeLimits(), null, binding);
        Events events = new Events();

        RuntimeHandle handle = runner.start(plan, events, new AntigravityCliDialect(), client, null);
        events.awaitTerminal();

        assertEquals(RuntimeTerminationReason.COMPLETED,
                runner.observe(handle).termination().orElseThrow(AssertionError::new).getReason());
        String stdin = Files.readString(capturedStdin, StandardCharsets.UTF_8);
        assertTrue(stdin.contains("<role_instructions>\\nFocus on security.\\n</role_instructions>"));
        String args = Files.readString(capturedArgs, StandardCharsets.UTF_8);
        assertTrue(args.contains("--dangerously-skip-permissions"));
        String env = Files.readString(envDump, StandardCharsets.UTF_8);
        assertTrue(!env.contains("AGENT_WEB_ORCH_TOKEN=") && !env.contains("OPENAI_API_KEY="));
        assertTrue(events.semanticTypes().contains("provider_session"));
    }

    private CliDialectProcessRunner newRunner(String rootName, RuntimeProcessRegistry registry) {
        ExecutorService executor = Executors.newCachedThreadPool();
        executors.add(executor);
        RuntimeCapabilityMaterializer capabilities = new RuntimeCapabilityMaterializer(
                Collections::emptyList, Collections::emptyList,
                ref -> new char[0], unusedRegistry());
        CliDialectProcessRunner runner = new CliDialectProcessRunner(
                new RuntimeWorkspaceMaterializer(tempDir.resolve(rootName)),
                capabilities,
                new RuntimeEventDecoder(new RuntimeOutputRedactor()),
                registry,
                executor);
        runners.add(runner);
        return runner;
    }

    private Path writeScript(String name, String content) throws Exception {
        Path path = tempDir.resolve(name);
        Files.writeString(path, content, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
        return path;
    }

    private void assertStrictlyIncreasingSequences(List<RuntimeEvent> list) {
        long prev = 0L;
        for (RuntimeEvent event : list) {
            assertTrue(event.getSequence() > prev, "sequence must strictly increase");
            prev = event.getSequence();
        }
    }

    private com.example.agentweb.domain.capability.CapabilityArtifactRegistry unusedRegistry() {
        return new com.example.agentweb.domain.capability.CapabilityArtifactRegistry() {
            @Override
            public void archiveCommand(
                    com.example.agentweb.domain.capability.CommandDefinition d) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void archiveSkill(
                    com.example.agentweb.domain.capability.SkillPackage s) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void archiveMcpServer(
                    com.example.agentweb.domain.capability.McpServerDefinition m) {
                throw new UnsupportedOperationException();
            }

            @Override
            public com.example.agentweb.domain.capability.CommandDefinition requireCommand(
                    String id, String version, String hash) {
                throw new UnsupportedOperationException();
            }

            @Override
            public com.example.agentweb.domain.capability.SkillPackage requireSkill(
                    String id, String version, String hash) {
                throw new UnsupportedOperationException();
            }

            @Override
            public com.example.agentweb.domain.capability.McpServerDefinition requireMcpServer(
                    String id, String version, String hash) {
                throw new UnsupportedOperationException();
            }
        };
    }

    /** 线程安全的事件收集器。 @since 2026-12-19 */
    private static final class Events implements RuntimeEventSink {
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
            assertTrue(terminal.await(10L, TimeUnit.SECONDS), "timed out waiting for terminal");
        }

        private List<String> agentChunks() {
            List<String> result = new ArrayList<String>();
            for (RuntimeEvent event : events) {
                for (RuntimeSemanticEvent semantic : event.getSemanticEvents()) {
                    if ("agent_chunk".equals(semantic.getEventType())) {
                        result.add((String) semantic.getData().get("content"));
                    }
                }
            }
            return result;
        }

        private List<String> semanticTypes() {
            List<String> result = new ArrayList<String>();
            for (RuntimeEvent event : events) {
                for (RuntimeSemanticEvent semantic : event.getSemanticEvents()) {
                    result.add(semantic.getEventType());
                }
            }
            return result;
        }
    }
}
