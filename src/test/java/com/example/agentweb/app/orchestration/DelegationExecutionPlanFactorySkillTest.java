package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.RuntimeVersionPolicy;
import com.example.agentweb.app.subagent.SubAgentCapabilityBindingResolver;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.capability.CapabilityArtifactRegistry;
import com.example.agentweb.domain.capability.SkillManifest;
import com.example.agentweb.domain.capability.SkillPackage;
import com.example.agentweb.domain.capability.SkillTrustSource;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.subagent.SubAgentCapabilitySelection;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import com.example.agentweb.infra.subagent.SubAgentJsonCodec;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies {@link DelegationExecutionPlanFactory} preserves role-owned archived
 * skills without intersecting against the parent master session's bound skills.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class DelegationExecutionPlanFactorySkillTest {

    @Test
    void create_shouldRetainRoleOwnedSkillEvenWhenParentModeHasNoSkills() {
        String pkgHash = CanonicalHashing.sha256("dev-tdd-skill");
        SkillManifest manifest = new SkillManifest(
                "dev-tdd", "v1", "TDD workflow",
                Set.of("WORKBENCH_STAGE"), Set.of(), Set.of("dev-tdd"),
                "SKILL.md", Set.of(), Collections.emptyList(), Set.of(),
                Set.of("CODEX", "ANTIGRAVITY"), SkillTrustSource.APPROVED_USER, Collections.emptyList());
        String entryContent = "---\nname: dev-tdd\n---\n";
        String entryHash = CanonicalHashing.sha256(entryContent.getBytes(StandardCharsets.UTF_8));
        SkillPackage skill = new SkillPackage(manifest, pkgHash, entryContent,
                Map.of("SKILL.md", entryHash), Map.of());
        CapabilityArtifactRegistry registry = mock(CapabilityArtifactRegistry.class);
        when(registry.requireSkill("dev-tdd", "v1", pkgHash)).thenReturn(skill);

        SubAgentCapabilityBindingResolver resolver = new SubAgentCapabilityBindingResolver(registry, "m0");
        SubAgentSnapshotCodec codec = new SubAgentJsonCodec(new ObjectMapper());
        DelegationExecutionPlanFactory factory = new DelegationExecutionPlanFactory(codec, resolver);

        SubAgentDraftConfig roleConfig = SubAgentDraftConfig.builder()
                .agentType(AgentType.CODEX)
                .mentionName("aiflow-coder-codex")
                .displayName("AI Flow Coder")
                .skills(List.of(new SubAgentCapabilitySelection("dev-tdd", "v1", true, pkgHash)))
                .workspaceAccess(SubAgentWorkspaceAccess.READ_ONLY)
                .build();
        String snapJson = codec.writeSnapshot("agent-coder", 1, "aiflow-coder-codex", "AI Flow Coder", roleConfig);
        AgentDelegation delegation = AgentDelegation.create(AgentDelegation.DelegationState.builder()
                .id("del-1")
                .parentRunId("run-1")
                .agentId("agent-coder")
                .revision(1)
                .sequenceNo(1)
                .taskPrompt("implement feature")
                .workspaceMode(DelegationWorkspaceMode.READ_ONLY)
                .snapshotJson(snapJson)
                .createdAt(Instant.now())
                .build());

        DelegationLaunchContext ctx = DelegationLaunchContext.builder()
                .ownerId("u1")
                .planId("plan-1")
                .workingDir("/tmp/ws")
                .runtimeVersionPolicy(RuntimeVersionPolicy.configured())
                .workspaceMode(DelegationWorkspaceMode.READ_ONLY)
                .build();
        AgentExecutionPlan child = factory.create(ctx, delegation, null);

        assertEquals(1, child.getCapabilityBinding().getSkills().size());
        assertEquals("dev-tdd", child.getCapabilityBinding().getSkills().get(0).getId());
    }
}
