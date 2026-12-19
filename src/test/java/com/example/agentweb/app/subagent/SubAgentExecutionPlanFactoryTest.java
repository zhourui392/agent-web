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
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link SubAgentExecutionPlanFactory} 支持 Codex 与 Antigravity 父会话及访问分级的单元测试。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class SubAgentExecutionPlanFactoryTest {

    private static final int CONTEXT_WINDOW = 64000;
    private static final int TIMEOUT_MINUTES = 5;
    private static final long MAX_OUTPUT_BYTES = 1024L * 1024L;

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

        SubAgentDraftConfig config = baseConfig(SubAgentWorkspaceAccess.INHERIT_YOLO);
        String snapshotJson = "{\"agentId\":\"agent-1\"}";
        when(codec.readSnapshot(snapshotJson)).thenReturn(
                new SubAgentSnapshotCodec.ExecutionSnapshot("agent-1", 1, "reviewer", "Reviewer", config));
        SubAgentInvocation invocation = new SubAgentInvocation(
                "inv-1", "run-1", "agent-1", 1, 0, snapshotJson, Instant.now());

        AgentExecutionPlan child = factory.create(parentPlan(AgentType.ANTIGRAVITY, binding), invocation);

        assertNotNull(child.getSubAgentBinding());
        assertEquals(AgentType.CODEX, child.getRuntimeSelection().getAgentType());
        assertEquals("inv-1", child.getExecutionIdentity().getExecutionId());
        assertEquals(SubAgentWorkspaceAccess.INHERIT_YOLO, child.getSubAgentBinding().getWorkspaceAccess());
    }

    @Test
    void create_shouldRestrictLayoutForReadOnlyAndKeepWritableLayoutForIsolatedWrite() {
        SubAgentSnapshotCodec codec = mock(SubAgentSnapshotCodec.class);
        SubAgentCapabilityBindingResolver resolver = mock(SubAgentCapabilityBindingResolver.class);
        ResolvedCapabilityBinding binding = ResolvedCapabilityBinding.resolve(
                "policy@1", "sub-agent/a1", "1", CanonicalHashing.sha256("a1"),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), "codex-cli/m0");
        when(resolver.resolve(anyString(), anyInt(), anyString(), any(), any(), any(), any()))
                .thenReturn(binding);
        SubAgentExecutionPlanFactory factory = new SubAgentExecutionPlanFactory(codec, resolver);

        when(codec.readSnapshot("ro")).thenReturn(new SubAgentSnapshotCodec.ExecutionSnapshot(
                "agent-1", 1, "reviewer", "Reviewer", baseConfig(SubAgentWorkspaceAccess.READ_ONLY)));
        when(codec.readSnapshot("rw")).thenReturn(new SubAgentSnapshotCodec.ExecutionSnapshot(
                "agent-1", 1, "coder", "Coder", baseConfig(SubAgentWorkspaceAccess.ISOLATED_WRITE)));

        AgentExecutionPlan readOnly = factory.create(parentPlan(AgentType.CODEX, binding),
                new SubAgentInvocation("inv-ro", "run-1", "agent-1", 1, 0, "ro", Instant.now()));
        assertEquals(SandboxMode.READ_ONLY, readOnly.getWorkspaceLayout().getSandboxMode());
        assertTrue(readOnly.getWorkspaceLayout().getWritableRoots().isEmpty());
        assertEquals(SubAgentWorkspaceAccess.READ_ONLY, readOnly.getSubAgentBinding().getWorkspaceAccess());

        AgentExecutionPlan isolatedWrite = factory.create(parentPlan(AgentType.CODEX, binding),
                new SubAgentInvocation("inv-rw", "run-1", "agent-1", 1, 1, "rw", Instant.now()));
        assertEquals(SandboxMode.WORKSPACE_WRITE, isolatedWrite.getWorkspaceLayout().getSandboxMode());
        assertEquals(Collections.singletonList("/tmp/w"), isolatedWrite.getWorkspaceLayout().getWritableRoots());
        assertEquals(SubAgentWorkspaceAccess.ISOLATED_WRITE,
                isolatedWrite.getSubAgentBinding().getWorkspaceAccess());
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

    @Test
    void create_shouldUseLocalCodexAndOmitUnconfiguredModelAndEffort() {
        SubAgentSnapshotCodec codec = mock(SubAgentSnapshotCodec.class);
        SubAgentCapabilityBindingResolver resolver = mock(SubAgentCapabilityBindingResolver.class);
        ResolvedCapabilityBinding binding = ResolvedCapabilityBinding.resolve(
                "policy@1", "sub-agent/a1", "1", CanonicalHashing.sha256("a1"),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), "codex-cli/m0");
        when(resolver.resolve(anyString(), anyInt(), anyString(), any(), any(), any(), any()))
                .thenReturn(binding);
        SubAgentExecutionPlanFactory factory = new SubAgentExecutionPlanFactory(codec, resolver);

        SubAgentDraftConfig legacyDefaults = SubAgentDraftConfig.builder()
                .mentionName("reviewer")
                .displayName("Reviewer")
                .endpoint("https://legacy.example/v1")
                .credentialReference("sub-agent-secret:LEGACY")
                .model("")
                .reasoningEffort("")
                .workspaceAccess(SubAgentWorkspaceAccess.READ_ONLY)
                .build();
        SubAgentDraftConfig explicitOverrides = SubAgentDraftConfig.builder()
                .mentionName("coder")
                .displayName("Coder")
                .endpoint("https://legacy.example/v1")
                .credentialReference("sub-agent-secret:LEGACY")
                .model("gpt-5")
                .reasoningEffort("high")
                .workspaceAccess(SubAgentWorkspaceAccess.READ_ONLY)
                .build();
        when(codec.readSnapshot("default-snap")).thenReturn(
                new SubAgentSnapshotCodec.ExecutionSnapshot("agent-1", 1, "reviewer", "Reviewer", legacyDefaults));
        when(codec.readSnapshot("override-snap")).thenReturn(
                new SubAgentSnapshotCodec.ExecutionSnapshot("agent-2", 1, "coder", "Coder", explicitOverrides));

        AgentExecutionPlan defaultChild = factory.create(parentPlan(AgentType.CODEX, binding),
                new SubAgentInvocation("inv-1", "run-1", "agent-1", 1, 0, "default-snap", Instant.now()));
        assertNull(defaultChild.getRuntimeSelection().getEndpoint());
        assertNull(defaultChild.getRuntimeSelection().getModel());
        assertNull(defaultChild.getRuntimeSelection().getReasoningEffort());
        assertNull(defaultChild.getSubAgentBinding().getCredentialReference());
        assertNull(defaultChild.getSubAgentBinding().getContextWindowTokens());

        AgentExecutionPlan overrideChild = factory.create(parentPlan(AgentType.CODEX, binding),
                new SubAgentInvocation("inv-2", "run-1", "agent-2", 1, 1, "override-snap", Instant.now()));
        assertNull(overrideChild.getRuntimeSelection().getEndpoint());
        assertEquals("gpt-5", overrideChild.getRuntimeSelection().getModel());
        assertEquals("high", overrideChild.getRuntimeSelection().getReasoningEffort());
        assertNull(overrideChild.getSubAgentBinding().getCredentialReference());
    }

    @Test
    void create_shouldPropagateAntigravityAgentTypeToChildSelection() {
        SubAgentSnapshotCodec codec = mock(SubAgentSnapshotCodec.class);
        SubAgentCapabilityBindingResolver resolver = mock(SubAgentCapabilityBindingResolver.class);
        ResolvedCapabilityBinding binding = ResolvedCapabilityBinding.resolve(
                "policy@1", "sub-agent/agy", "1", CanonicalHashing.sha256("agy"),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), "antigravity-cli/m0");
        when(resolver.resolve(anyString(), anyInt(), anyString(), any(), any(), any(), any()))
                .thenReturn(binding);
        SubAgentExecutionPlanFactory factory = new SubAgentExecutionPlanFactory(codec, resolver);

        SubAgentDraftConfig agyConfig = SubAgentDraftConfig.builder()
                .agentType(AgentType.ANTIGRAVITY)
                .mentionName("agy-reviewer")
                .displayName("AGY Reviewer")
                .model("gemini-4-neon-high")
                .reasoningEffort("")
                .workspaceAccess(SubAgentWorkspaceAccess.READ_ONLY)
                .build();
        when(codec.readSnapshot("agy-snap")).thenReturn(
                new SubAgentSnapshotCodec.ExecutionSnapshot("agent-agy", 1, "agy-reviewer", "AGY Reviewer", agyConfig));

        AgentExecutionPlan child = factory.create(parentPlan(AgentType.CODEX, binding),
                new SubAgentInvocation("inv-agy", "run-1", "agent-agy", 1, 0, "agy-snap", Instant.now()));

        assertEquals(AgentType.ANTIGRAVITY, child.getRuntimeSelection().getAgentType());
        assertNull(child.getRuntimeSelection().getEndpoint());
        assertNull(child.getSubAgentBinding().getCredentialReference());
        assertEquals("gemini-4-neon-high", child.getRuntimeSelection().getModel());
        assertNull(child.getRuntimeSelection().getReasoningEffort());
    }

    private SubAgentDraftConfig baseConfig(SubAgentWorkspaceAccess access) {
        return SubAgentDraftConfig.builder()
                .mentionName("reviewer")
                .displayName("Reviewer")
                .description("desc")
                .endpoint("https://gateway.example.com/v1")
                .credentialReference("sub-agent-secret:k1")
                .model("gpt-5")
                .reasoningEffort("medium")
                .contextWindowTokens(CONTEXT_WINDOW)
                .globalPrompt("Be strict")
                .workspaceAccess(access)
                .build();
    }

    private AgentExecutionPlan parentPlan(AgentType agentType, ResolvedCapabilityBinding binding) {
        return new AgentExecutionPlan(
                new ExecutionIdentity("run-1", "u1", "chat:s1", "s1", 1L),
                new RuntimeSelection(agentType, RuntimeVersionPolicy.configured()),
                new PromptPayload("hi", CanonicalHashing.sha256("hi"), HistoryDelivery.PROMPT_PREFIX),
                new WorkspaceLayout("/tmp/w", Collections.singletonList("/tmp/w"),
                        Collections.singletonList("/tmp/w"), SandboxMode.WORKSPACE_WRITE),
                binding,
                new RuntimeLimits(Duration.ofMinutes(TIMEOUT_MINUTES), MAX_OUTPUT_BYTES));
    }
}
