package com.example.agentweb.app.subagent;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.ExecutionIdentity;
import com.example.agentweb.app.runtime.port.HistoryDelivery;
import com.example.agentweb.app.runtime.port.PromptPayload;
import com.example.agentweb.app.runtime.port.RuntimeLimits;
import com.example.agentweb.app.runtime.port.RuntimeSelection;
import com.example.agentweb.app.runtime.port.RuntimeVersionPolicy;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentInvocation;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link SubAgentExecutionPlanFactory} 支持 Codex 与 Antigravity 父会话的单元测试。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class SubAgentExecutionPlanFactoryTest {

    @Test
    void create_shouldAllowAntigravityParentSessionAndKeepChildCodexSelection() {
        SubAgentSnapshotCodec codec = mock(SubAgentSnapshotCodec.class);
        SubAgentCapabilityBindingResolver resolver = mock(SubAgentCapabilityBindingResolver.class);
        ResolvedCapabilityBinding binding = ResolvedCapabilityBinding.resolve(
                "policy@1", "sub-agent/a1", "1", CanonicalHashing.sha256("a1"),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), "codex-cli/m0");
        when(resolver.resolve(anyString(), anyInt(), anyString(), any(), any(), any(), any()))
                .thenReturn(binding);
        SubAgentExecutionPlanFactory factory = new SubAgentExecutionPlanFactory(codec, resolver);

        SubAgentDraftConfig config = new SubAgentDraftConfig(
                "reviewer", "Reviewer", "desc", "https://gateway.example.com/v1",
                "sub-agent-secret:k1", "gpt-5", "medium", 64000,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), "Be strict");
        String snapshotJson = "{\"agentId\":\"agent-1\"}";
        when(codec.readSnapshot(snapshotJson)).thenReturn(
                new SubAgentSnapshotCodec.ExecutionSnapshot("agent-1", 1, "reviewer", "Reviewer", config));
        SubAgentInvocation invocation = new SubAgentInvocation(
                "inv-1", "run-1", "agent-1", 1, 0, snapshotJson, Instant.now());

        AgentExecutionPlan child = factory.create(parentPlan(AgentType.ANTIGRAVITY, binding), invocation);

        assertNotNull(child.getSubAgentBinding());
        assertEquals(AgentType.CODEX, child.getRuntimeSelection().getAgentType());
        assertEquals("inv-1", child.getExecutionIdentity().getExecutionId());
    }

    @Test
    void create_shouldRejectNativeParentSession() {
        SubAgentSnapshotCodec codec = mock(SubAgentSnapshotCodec.class);
        SubAgentCapabilityBindingResolver resolver = mock(SubAgentCapabilityBindingResolver.class);
        SubAgentExecutionPlanFactory factory = new SubAgentExecutionPlanFactory(codec, resolver);
        ResolvedCapabilityBinding binding = ResolvedCapabilityBinding.resolve(
                "policy@1", "chat", "1", CanonicalHashing.sha256("chat"),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), "m0");
        SubAgentInvocation invocation = new SubAgentInvocation(
                "inv-1", "run-1", "agent-1", 1, 0, "{}", Instant.now());

        assertThrows(IllegalStateException.class,
                () -> factory.create(parentPlan(AgentType.NATIVE, binding), invocation));
    }

    private AgentExecutionPlan parentPlan(AgentType agentType, ResolvedCapabilityBinding binding) {
        return new AgentExecutionPlan(
                new ExecutionIdentity("run-1", "u1", "chat:s1", "s1", 1L),
                new RuntimeSelection(agentType, RuntimeVersionPolicy.configured()),
                new PromptPayload("hi", CanonicalHashing.sha256("hi"), HistoryDelivery.PROMPT_PREFIX),
                new WorkspaceLayout("/tmp/w", Collections.singletonList("/tmp/w"),
                        Collections.singletonList("/tmp/w"), SandboxMode.WORKSPACE_WRITE),
                binding,
                new RuntimeLimits(Duration.ofMinutes(5), 1024L * 1024L));
    }
}
