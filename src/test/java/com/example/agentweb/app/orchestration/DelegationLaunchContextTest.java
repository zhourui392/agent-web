package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.RuntimeVersionPolicy;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.subagent.SubAgentCapabilityBindingResolver;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies {@link DelegationLaunchContext} builds isolated child execution plans
 * without requiring an in-memory lease.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class DelegationLaunchContextTest {

    @TempDir
    Path tempDir;

    @Test
    void buildsReadOnlyChildPlanFromNeutralLaunchContext() {
        SubAgentSnapshotCodec codec = mock(SubAgentSnapshotCodec.class);
        SubAgentCapabilityBindingResolver resolver = mock(SubAgentCapabilityBindingResolver.class);
        SubAgentDraftConfig config = SubAgentDraftConfig.builder()
                .agentType(AgentType.CODEX).mentionName("aiflow-scout").displayName("Scout").build();
        when(codec.readSnapshot(anyString())).thenReturn(
                new SubAgentSnapshotCodec.ExecutionSnapshot("agent-1", 1, "aiflow-scout", "Scout", config));
        ResolvedCapabilityBinding emptyBinding = ResolvedCapabilityBinding.resolve(
                "workflow@1", "workflow/sm", "1", "a".repeat(64),
                Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), "m0");
        when(resolver.resolveForDelegation(anyString(), anyInt(), anyString(), any()))
                .thenReturn(emptyBinding);

        DelegationExecutionPlanFactory factory = new DelegationExecutionPlanFactory(codec, resolver);
        String ws = tempDir.toAbsolutePath().normalize().toString();
        DelegationLaunchContext ctx = DelegationLaunchContext.builder()
                .ownerId("user-1").planId("plan-sm-1").workingDir(ws)
                .runtimeVersionPolicy(RuntimeVersionPolicy.configured())
                .workspaceMode(DelegationWorkspaceMode.READ_ONLY)
                .stagePhase("RESEARCHING").attemptNo(1).maxDelegationTimeoutSeconds(300)
                .build();
        AgentDelegation del = AgentDelegation.create(AgentDelegation.DelegationState.builder()
                .id("del-1").planId("plan-sm-1").agentId("agent-1").revision(1).sequenceNo(1)
                .taskPrompt("Scout repo").workspaceMode(DelegationWorkspaceMode.READ_ONLY)
                .snapshotJson("{}").createdAt(Instant.parse("2026-12-20T01:00:00Z")).build());

        AgentExecutionPlan plan = factory.create(ctx, del, null);
        assertEquals("user-1", plan.getExecutionIdentity().getOwnerId());
        assertEquals("plan:plan-sm-1#del:del-1", plan.getExecutionIdentity().getOriginReference());
        assertEquals(SandboxMode.READ_ONLY, plan.getWorkspaceLayout().getSandboxMode());
        assertEquals(300L, plan.getRuntimeLimits().getTimeout().toSeconds());
        assertNull(plan.getExecutionIdentity().getConversationId());
    }
}
