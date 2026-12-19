package com.example.agentweb.infra.agentrun;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.ExecutionIdentity;
import com.example.agentweb.app.runtime.port.HistoryDelivery;
import com.example.agentweb.app.runtime.port.PromptPayload;
import com.example.agentweb.app.runtime.port.RuntimeEventSink;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeLimits;
import com.example.agentweb.app.runtime.port.RuntimeSelection;
import com.example.agentweb.app.runtime.port.RuntimeVersionPolicy;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.config.EnvProperties;
import com.example.agentweb.config.cli.AgentCliProperties;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.infra.cli.AntigravityCliDialect;
import com.example.agentweb.infra.cli.CliDialect;
import com.example.agentweb.infra.git.GitProcessEnvCustomizer;
import com.example.agentweb.infra.runtime.AgentProcessKernel;
import com.example.agentweb.infra.runtime.ProcessEnvironmentSanitizer;
import com.example.agentweb.infra.runtime.profile.AgentRuntimeProfileCatalog;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CLI Runtime start 在缺省 Profile 时继承本机登录态。
 *
 * @author alex
 * @since 2026-08-19
 */
class CliAgentRuntimeTest {

    @Test
    void should_StartCodexWithInheritedCliLogin_When_ProfileIsAbsent() {
        AgentProcessKernel kernel = mock(AgentProcessKernel.class);
        RuntimeHandle handle = new RuntimeHandle("chat-run-1", "handle-1");
        when(kernel.start(any(), any(), any(), any(), isNull())).thenReturn(handle);
        CliDialect dialect = mock(CliDialect.class);
        when(dialect.type()).thenReturn(AgentType.CODEX);
        CliAgentRuntime runtime = new CliAgentRuntime(
                new AgentCliProperties(), new EnvProperties(),
                mock(GitProcessEnvCustomizer.class),
                new ProcessEnvironmentSanitizer(), kernel,
                new AgentRuntimeProfileCatalog(List.of()),
                List.of(dialect));

        RuntimeHandle started = runtime.start(codexPlanWithoutProfile(), event -> { });

        assertSame(handle, started);
        verify(kernel).start(any(AgentExecutionPlan.class), any(RuntimeEventSink.class),
                eq(dialect), any(AgentCliProperties.Client.class), isNull());
    }

    @Test
    void should_DelegateAntigravityResumeAndNormalizationToRegisteredDialect() {
        CliAgentRuntime runtime = new CliAgentRuntime(
                new AgentCliProperties(), new EnvProperties(),
                mock(GitProcessEnvCustomizer.class),
                List.of(new AntigravityCliDialect()));

        String line = "{\"event\":\"init\",\"conversation_id\":\"agy-conv-1\"}";
        assertEquals("agy-conv-1", runtime.extractResumeId(AgentType.ANTIGRAVITY, line));
        assertTrue(runtime.normalizeChunk(AgentType.ANTIGRAVITY, line)
                .get(0).contains("\"session_id\":\"agy-conv-1\""));
    }

    @Test
    void should_StartSubAgentWithLocalCodexWithoutSecretResolution() {
        AgentProcessKernel kernel = mock(AgentProcessKernel.class);
        RuntimeHandle handle = new RuntimeHandle("inv-1", "handle-sub-1");
        when(kernel.start(any(), any(), any(), any(), isNull())).thenReturn(handle);
        CliDialect dialect = mock(CliDialect.class);
        when(dialect.type()).thenReturn(AgentType.CODEX);
        CliAgentRuntime runtime = new CliAgentRuntime(
                new AgentCliProperties(), new EnvProperties(),
                mock(GitProcessEnvCustomizer.class),
                new ProcessEnvironmentSanitizer(), kernel,
                new AgentRuntimeProfileCatalog(List.of()),
                List.of(dialect));
        AgentExecutionPlan base = codexPlanWithoutProfile();
        com.example.agentweb.app.runtime.port.SubAgentBinding binding =
                com.example.agentweb.app.runtime.port.SubAgentBinding.builder()
                        .agentId("agent-local")
                        .revision(1)
                        .configurationHash("a".repeat(64))
                        .build();
        AgentExecutionPlan subAgentPlan = new AgentExecutionPlan(
                base.getExecutionIdentity(), base.getRuntimeSelection(),
                base.getPromptPayload(), base.getWorkspaceLayout(),
                base.getCapabilityBinding(), base.getRuntimeLimits(), null, binding);

        RuntimeHandle started = runtime.start(subAgentPlan, event -> { });

        assertSame(handle, started);
        verify(kernel).start(eq(subAgentPlan), any(RuntimeEventSink.class),
                eq(dialect), any(AgentCliProperties.Client.class), isNull());
    }

    private AgentExecutionPlan codexPlanWithoutProfile() {
        String prompt = "hi";
        return new AgentExecutionPlan(
                new ExecutionIdentity("chat-run-1", "admin", "chat:session-1"),
                new RuntimeSelection(AgentType.CODEX, RuntimeVersionPolicy.configured()),
                new PromptPayload(prompt, CanonicalHashing.sha256(prompt),
                        HistoryDelivery.PROMPT_PREFIX),
                new WorkspaceLayout("/workspace/agent-web",
                        Collections.singletonList("/workspace/agent-web"),
                        Collections.singletonList("/workspace/agent-web"),
                        SandboxMode.WORKSPACE_WRITE),
                ResolvedCapabilityBinding.resolve(
                        "policy@1", "chat-default", "1",
                        CanonicalHashing.sha256("chat-default@1"),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        "common-runtime@1"),
                new RuntimeLimits(Duration.ofMinutes(30), 8_388_608L));
    }
}
