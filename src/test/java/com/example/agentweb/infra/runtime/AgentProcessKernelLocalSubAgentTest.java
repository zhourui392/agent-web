package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.RuntimeEvent;
import com.example.agentweb.app.runtime.port.RuntimeEventSink;
import com.example.agentweb.app.runtime.port.RuntimeEventType;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeTerminationReason;
import com.example.agentweb.app.runtime.port.SubAgentBinding;
import com.example.agentweb.domain.capability.CapabilityArtifactRegistry;
import com.example.agentweb.domain.capability.CommandDefinition;
import com.example.agentweb.domain.capability.McpServerDefinition;
import com.example.agentweb.domain.capability.SkillPackage;
import com.example.agentweb.support.RealTempDir;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link AgentProcessKernel} 在无 hooks 子 agent 下继承宿主 HOME 与默认配置的测试。
 *
 * @author alex
 * @since 2026-12-20
 */
class AgentProcessKernelLocalSubAgentTest {

    @RealTempDir
    Path tempDir;

    private AgentProcessKernel kernel;
    private ExecutorService executor;

    @AfterEach
    void tearDown() {
        if (kernel != null) {
            kernel.close();
        }
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @Test
    void subAgentWithoutHooksInheritsHostHomeAndOmitsUnconfiguredOverrides() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-local-sub-agent"));
        String hostHome = System.getenv("HOME");
        Path script = tempDir.resolve("local-sub-agent.sh");
        Files.write(script, ("#!/bin/sh\n"
                + "if [ \"$HOME\" != '" + hostHome + "' ]; then exit 42; fi\n"
                + "case \"$*\" in *--model*|*model_reasoning_effort=*) exit 43 ;; esac\n"
                + "cat >/dev/null\n"
                + "printf '%s\\n' '{\"type\":\"turn.completed\"}'\n")
                .getBytes(StandardCharsets.UTF_8));
        assertTrue(script.toFile().setExecutable(true));
        executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "runtime-kernel-local-test");
            thread.setDaemon(true);
            return thread;
        });
        RuntimeCapabilityMaterializer capabilityMaterializer = new RuntimeCapabilityMaterializer(
                Collections::emptyList, Collections::emptyList,
                reference -> new char[0], unusedArtifactRegistry());
        kernel = new AgentProcessKernel(
                new RuntimeCommandFactory(script.toString()),
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-local-sub-agent")),
                capabilityMaterializer,
                new RuntimeEventDecoder(new RuntimeOutputRedactor()),
                new RuntimeProcessRegistry(), new RuntimeCleanup(), executor,
                System::nanoTime);
        AgentExecutionPlan base = RuntimePlanFixtures.readOnly(
                "exec-local-sub-agent", primary, Collections.singletonList(primary));
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId("agent-local")
                .revision(1)
                .configurationHash("f".repeat(64))
                .build();
        AgentExecutionPlan plan = new AgentExecutionPlan(
                base.getExecutionIdentity(), base.getRuntimeSelection(),
                base.getPromptPayload(), base.getWorkspaceLayout(),
                base.getCapabilityBinding(), base.getRuntimeLimits(), null, binding);
        CountDownLatch terminal = new CountDownLatch(1);
        RuntimeEventSink sink = (RuntimeEvent event) -> {
            if (event.getType() == RuntimeEventType.TERMINATED) {
                terminal.countDown();
            }
        };

        RuntimeHandle handle = kernel.start(plan, sink);

        assertTrue(terminal.await(8L, TimeUnit.SECONDS));
        assertEquals(RuntimeTerminationReason.COMPLETED,
                kernel.observe(handle).termination().orElseThrow(AssertionError::new).getReason());
    }

    private static CapabilityArtifactRegistry unusedArtifactRegistry() {
        return new CapabilityArtifactRegistry() {
            @Override
            public void archiveCommand(CommandDefinition definition) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void archiveSkill(SkillPackage skillPackage) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void archiveMcpServer(McpServerDefinition definition) {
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
}
