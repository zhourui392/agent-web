package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.ExecutionIdentity;
import com.example.agentweb.app.runtime.port.HistoryDelivery;
import com.example.agentweb.app.runtime.port.PromptPayload;
import com.example.agentweb.app.runtime.port.RuntimeLimits;
import com.example.agentweb.app.runtime.port.RuntimeSelection;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.runtime.port.SubAgentBinding;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.app.subagent.SubAgentCapabilityBindingResolver;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import com.example.agentweb.domain.orchestration.DelegationWorktree;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.Objects;

/**
 * Builds isolated child {@link AgentExecutionPlan} instances for dynamic role
 * delegations. Child plans never carry {@code orchestrationMcpBinding} and
 * always enforce {@code READ_ONLY} or {@code ISOLATED_WRITE} grading.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
public class DelegationExecutionPlanFactory {

    private final SubAgentSnapshotCodec snapshotCodec;
    private final SubAgentCapabilityBindingResolver capabilityResolver;

    /**
     * Constructs the delegation execution plan factory.
     *
     * @param snapshotCodec      role snapshot codec
     * @param capabilityResolver capability binding resolver
     */
    public DelegationExecutionPlanFactory(SubAgentSnapshotCodec snapshotCodec,
                                          SubAgentCapabilityBindingResolver capabilityResolver) {
        this.snapshotCodec = Objects.requireNonNull(snapshotCodec, "snapshotCodec");
        this.capabilityResolver = Objects.requireNonNull(capabilityResolver, "capabilityResolver");
    }

    /**
     * Builds the child execution plan for a delegation.
     *
     * @param lease      active parent run lease
     * @param delegation persisted delegation aggregate
     * @param worktree   isolated worktree for {@code ISOLATED_WRITE}, or {@code null} for read-only
     * @param resumeId   optional CLI resume ID when continuing an earlier turn
     * @return immutable child execution plan without orchestration MCP access
     */
    public AgentExecutionPlan create(OrchestrationLease lease,
                                     AgentDelegation delegation,
                                     DelegationWorktree worktree,
                                     String resumeId) {
        Objects.requireNonNull(lease, "lease");
        Objects.requireNonNull(delegation, "delegation");
        AgentExecutionPlan parent = lease.getParentPlan();
        SubAgentSnapshotCodec.ExecutionSnapshot snapshot =
                snapshotCodec.readSnapshot(delegation.getSnapshotJson());
        SubAgentDraftConfig config = snapshot.configuration();
        ResolvedCapabilityBinding capabilities = capabilityResolver.resolve(
                snapshot.agentId(), snapshot.revision(), config.configurationHash(),
                config, parent.getCapabilityBinding(), parent.getRequiredSkillIds(),
                parent.getRequiredMcpServerIds());
        RuntimeSelection selection = new RuntimeSelection(
                null, AgentType.CODEX, config.getEndpoint(), config.getModel(),
                config.getReasoningEffort(), null,
                parent.getRuntimeSelection().getRuntimeVersionPolicy());
        ExecutionIdentity identity = new ExecutionIdentity(
                delegation.getId(), parent.getExecutionIdentity().getOwnerId(),
                parent.getExecutionIdentity().getOriginReference() + "#del:" + delegation.getId(),
                parent.getExecutionIdentity().getConversationId(),
                parent.getExecutionIdentity().getUserMessageId());
        PromptPayload prompt = new PromptPayload(
                delegation.getTaskPrompt(),
                CanonicalHashing.sha256(delegation.getTaskPrompt()),
                HistoryDelivery.PROMPT_PREFIX);
        SubAgentWorkspaceAccess graded = resolveGradedAccess(delegation.getWorkspaceMode());
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId(snapshot.agentId())
                .revision(snapshot.revision())
                .configurationHash(config.configurationHash())
                .credentialReference(config.getCredentialReference())
                .contextWindowTokens(config.getContextWindowTokens())
                .developerInstructions(config.getGlobalPrompt())
                .hooks(config.getHooks())
                .workspaceAccess(graded)
                .build();
        WorkspaceLayout layout = resolveLayout(parent.getWorkspaceLayout(), delegation.getWorkspaceMode(), worktree);
        Duration timeout = Duration.ofSeconds(lease.getPolicy().getMaxDelegationTimeoutSeconds());
        RuntimeLimits limits = new RuntimeLimits(timeout, parent.getRuntimeLimits().getMaxOutputBytes());
        return new AgentExecutionPlan(identity, selection, prompt, layout, capabilities, limits, resumeId, binding);
    }

    private SubAgentWorkspaceAccess resolveGradedAccess(DelegationWorkspaceMode mode) {
        return mode == DelegationWorkspaceMode.READ_ONLY
                ? SubAgentWorkspaceAccess.READ_ONLY
                : SubAgentWorkspaceAccess.ISOLATED_WRITE;
    }

    private WorkspaceLayout resolveLayout(WorkspaceLayout parentLayout,
                                          DelegationWorkspaceMode mode,
                                          DelegationWorktree worktree) {
        if (mode == DelegationWorkspaceMode.READ_ONLY) {
            return new WorkspaceLayout(
                    parentLayout.getPrimaryRepositoryRoot(),
                    parentLayout.getReadableRoots(),
                    Collections.emptyList(),
                    SandboxMode.READ_ONLY);
        }
        if (worktree == null) {
            throw new IllegalStateException("ISOLATED_WRITE delegation requires an allocated worktree");
        }
        String wtRoot = worktree.primaryWorktreePath();
        return new WorkspaceLayout(
                wtRoot,
                Collections.singletonList(wtRoot),
                Collections.singletonList(wtRoot),
                SandboxMode.WORKSPACE_WRITE);
    }
}
