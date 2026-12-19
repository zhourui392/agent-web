package com.example.agentweb.infra.agentrun;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.AgentRuntimeSurface;
import com.example.agentweb.app.runtime.port.ExecutionIdentity;
import com.example.agentweb.app.runtime.port.HistoryDelivery;
import com.example.agentweb.app.runtime.port.PromptPayload;
import com.example.agentweb.app.runtime.port.RuntimeEventSink;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeLimits;
import com.example.agentweb.app.runtime.port.RuntimeSelection;
import com.example.agentweb.app.runtime.port.RuntimeVersionPolicy;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.runtime.port.SubAgentBinding;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.config.cli.AgentCliProperties;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.runtime.RunMode;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.subagent.SubAgentHookDefinition;
import com.example.agentweb.infra.cli.AntigravityCliDialect;
import com.example.agentweb.infra.runtime.CliDialectProcessRunner;
import com.example.agentweb.infra.runtime.profile.AgentRuntimeProfile;
import com.example.agentweb.infra.runtime.profile.AgentRuntimeProfileCatalog;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AntigravityCliAgentRuntime} 单元测试。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class AntigravityCliAgentRuntimeTest {

    @Test
    void supportedTypes_shouldContainOnlyAntigravity() {
        AntigravityCliAgentRuntime runtime = new AntigravityCliAgentRuntime(
                new AgentCliProperties(),
                new AgentRuntimeProfileCatalog(List.of()),
                new AntigravityCliDialect(),
                mock(CliDialectProcessRunner.class));

        assertEquals(Set.of(AgentType.ANTIGRAVITY), runtime.supportedTypes());
    }

    @Test
    void start_withoutProfile_shouldDelegateWithNullApiKey() {
        CliDialectProcessRunner runner = mock(CliDialectProcessRunner.class);
        AntigravityCliDialect dialect = new AntigravityCliDialect();
        AgentCliProperties properties = new AgentCliProperties();
        RuntimeHandle expected = new RuntimeHandle("run-1", "handle-1");
        when(runner.start(any(), any(), eq(dialect), eq(properties.getAntigravity()), isNull()))
                .thenReturn(expected);
        AntigravityCliAgentRuntime runtime = new AntigravityCliAgentRuntime(
                properties, new AgentRuntimeProfileCatalog(List.of()), dialect, runner);

        RuntimeHandle actual = runtime.start(plan(null, null), event -> { });

        assertSame(expected, actual);
        verify(runner).start(any(AgentExecutionPlan.class), any(RuntimeEventSink.class),
                eq(dialect), eq(properties.getAntigravity()), isNull());
    }

    @Test
    void start_withMatchingEnabledProfile_shouldPassProfileApiKey() {
        CliDialectProcessRunner runner = mock(CliDialectProcessRunner.class);
        AntigravityCliDialect dialect = new AntigravityCliDialect();
        AgentCliProperties properties = new AgentCliProperties();
        AgentRuntimeProfile profile = new AgentRuntimeProfile(
                "agy-api", AgentType.ANTIGRAVITY, "https://gemini.example", "secret-key",
                "gemini-4-neon-high", Set.of("gemini-4-neon-high"),
                "high", Set.of("high"), null,
                Set.of(AgentRuntimeSurface.CHAT), Set.of(RunMode.DISCUSS_READ_ONLY), true);
        RuntimeHandle expected = new RuntimeHandle("run-2", "handle-2");
        when(runner.start(any(), any(), eq(dialect),
                eq(properties.getAntigravity()), eq("secret-key"))).thenReturn(expected);
        AntigravityCliAgentRuntime runtime = new AntigravityCliAgentRuntime(
                properties, new AgentRuntimeProfileCatalog(List.of(profile)), dialect, runner);

        RuntimeHandle actual = runtime.start(plan("agy-api", null), event -> { });

        assertSame(expected, actual);
    }

    @Test
    void start_withMismatchedProfileOrSubAgentWithProfileOrHooks_shouldThrow() {
        AgentRuntimeProfile codexProfile = new AgentRuntimeProfile(
                "codex-only", AgentType.CODEX, null, null,
                "gpt-5.6-sol", Set.of("gpt-5.6-sol"),
                "high", Set.of("high"), null,
                Set.of(AgentRuntimeSurface.CHAT), Set.of(RunMode.DISCUSS_READ_ONLY), true);
        AntigravityCliAgentRuntime runtime = new AntigravityCliAgentRuntime(
                new AgentCliProperties(),
                new AgentRuntimeProfileCatalog(List.of(codexProfile)),
                new AntigravityCliDialect(),
                mock(CliDialectProcessRunner.class));

        assertThrows(IllegalStateException.class,
                () -> runtime.start(plan("codex-only", null), event -> { }));
        SubAgentBinding withHooks = SubAgentBinding.builder()
                .agentId("sub-1")
                .revision(1)
                .configurationHash("a".repeat(64))
                .hooks(List.of(new SubAgentHookDefinition("g", "PreToolUse", "Bash", 30, "exit 0")))
                .build();
        assertThrows(IllegalStateException.class,
                () -> runtime.start(plan(null, withHooks), event -> { }));
        SubAgentBinding plain = SubAgentBinding.builder()
                .agentId("sub-2")
                .revision(1)
                .configurationHash("b".repeat(64))
                .build();
        assertThrows(IllegalStateException.class,
                () -> runtime.start(plan("agy-profile", plain), event -> { }));
    }

    @Test
    void start_withAntigravitySubAgent_shouldDelegateWithNullApiKey() {
        CliDialectProcessRunner runner = mock(CliDialectProcessRunner.class);
        AntigravityCliDialect dialect = new AntigravityCliDialect();
        AgentCliProperties properties = new AgentCliProperties();
        RuntimeHandle expected = new RuntimeHandle("inv-agy", "handle-agy");
        when(runner.start(any(), any(), eq(dialect), eq(properties.getAntigravity()), isNull()))
                .thenReturn(expected);
        AntigravityCliAgentRuntime runtime = new AntigravityCliAgentRuntime(
                properties, new AgentRuntimeProfileCatalog(List.of()), dialect, runner);
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId("sub-agy")
                .revision(1)
                .configurationHash("c".repeat(64))
                .developerInstructions("Be concise")
                .build();

        RuntimeHandle actual = runtime.start(plan(null, binding), event -> { });

        assertSame(expected, actual);
        verify(runner).start(any(AgentExecutionPlan.class), any(RuntimeEventSink.class),
                eq(dialect), eq(properties.getAntigravity()), isNull());
    }

    private AgentExecutionPlan plan(String profileId, SubAgentBinding subAgentBinding) {
        return new AgentExecutionPlan(
                new ExecutionIdentity("run-1", "owner", "chat:session-1"),
                new RuntimeSelection(profileId, AgentType.ANTIGRAVITY, null, null, null,
                        null, RuntimeVersionPolicy.configured()),
                new PromptPayload("hi", CanonicalHashing.sha256("hi"),
                        HistoryDelivery.PROMPT_PREFIX),
                new WorkspaceLayout("/workspace/agent-web",
                        Collections.singletonList("/workspace/agent-web"),
                        Collections.singletonList("/workspace/agent-web"),
                        SandboxMode.WORKSPACE_WRITE),
                ResolvedCapabilityBinding.resolve("policy@1", "chat-default", "1",
                        CanonicalHashing.sha256("chat-default@1"),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        "common-runtime@1"),
                new RuntimeLimits(Duration.ofMinutes(30), 8_388_608L),
                null, subAgentBinding);
    }
}
