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
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
     * Builds the child execution plan from a neutral {@link DelegationLaunchContext}.
     *
     * @param context    neutral execution launch context
     * @param delegation persisted delegation aggregate
     * @param options    worktree, inspect worktree, resume ID, and prompt prefix options
     * @return immutable child execution plan without orchestration MCP access
     */
    public AgentExecutionPlan create(DelegationLaunchContext context,
                                     AgentDelegation delegation,
                                     PlanBuildOptions options) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(delegation, "delegation");
        PlanBuildOptions safeOptions = options == null ? PlanBuildOptions.EMPTY : options;
        SubAgentSnapshotCodec.ExecutionSnapshot snapshot =
                snapshotCodec.readSnapshot(delegation.getSnapshotJson());
        SubAgentDraftConfig config = snapshot.configuration();
        ResolvedCapabilityBinding capabilities = capabilityResolver.resolveForDelegation(
                snapshot.agentId(), snapshot.revision(), config.configurationHash(), config);
        RuntimeSelection selection = new RuntimeSelection(
                null, config.getAgentType(), null, config.getModel(),
                config.getReasoningEffort(), null, context.runtimeVersionPolicy());
        ExecutionIdentity identity = new ExecutionIdentity(
                delegation.getId(), context.ownerId(),
                context.originReference() + "#del:" + delegation.getId(),
                context.conversationId(), context.userMessageId());
        String effectivePrompt = safeOptions.promptPrefix() == null
                ? delegation.getTaskPrompt()
                : safeOptions.promptPrefix() + delegation.getTaskPrompt();
        PromptPayload prompt = new PromptPayload(
                effectivePrompt, CanonicalHashing.sha256(effectivePrompt), HistoryDelivery.PROMPT_PREFIX);
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId(snapshot.agentId())
                .revision(snapshot.revision())
                .configurationHash(config.configurationHash())
                .credentialReference(null)
                .contextWindowTokens(config.getContextWindowTokens())
                .developerInstructions(config.getGlobalPrompt())
                .hooks(config.getHooks())
                .workspaceAccess(resolveGradedAccess(delegation.getWorkspaceMode()))
                .build();
        WorkspaceLayout layout = resolveLayout(
                context.workspaceLayout(), delegation.getWorkspaceMode(),
                safeOptions.allocatedWorktree(), safeOptions.inspectWorktree());
        RuntimeLimits limits = context.toRuntimeLimits();
        return new AgentExecutionPlan(
                identity, selection, prompt, layout, capabilities, limits, safeOptions.resumeId(), binding);
    }

    private SubAgentWorkspaceAccess resolveGradedAccess(DelegationWorkspaceMode mode) {
        return mode == DelegationWorkspaceMode.READ_ONLY
                ? SubAgentWorkspaceAccess.READ_ONLY
                : SubAgentWorkspaceAccess.ISOLATED_WRITE;
    }

    private WorkspaceLayout resolveLayout(WorkspaceLayout parentLayout,
                                          DelegationWorkspaceMode mode,
                                          DelegationWorktree worktree,
                                          DelegationWorktree inspectWorktree) {
        if (mode == DelegationWorkspaceMode.READ_ONLY) {
            if (inspectWorktree != null) {
                String inspectRoot = inspectWorktree.primaryWorktreePath();
                List<String> readable = new ArrayList<>();
                readable.add(inspectRoot);
                readable.addAll(parentLayout.getReadableRoots());
                return new WorkspaceLayout(inspectRoot, Collections.unmodifiableList(readable),
                        Collections.emptyList(), SandboxMode.READ_ONLY);
            }
            return new WorkspaceLayout(parentLayout.getPrimaryRepositoryRoot(), parentLayout.getReadableRoots(),
                    Collections.emptyList(), SandboxMode.READ_ONLY);
        }
        if (worktree == null) {
            throw new IllegalStateException("ISOLATED_WRITE delegation requires an allocated worktree");
        }
        String wtRoot = worktree.primaryWorktreePath();
        return new WorkspaceLayout(wtRoot, Collections.singletonList(wtRoot),
                Collections.singletonList(wtRoot), SandboxMode.WORKSPACE_WRITE);
    }

    /**
     * Optional execution-plan parameters for serial handoff and inspection.
     *
     * @param allocatedWorktree allocated write worktree
     * @param inspectWorktree   read-only upstream worktree to mount
     * @param resumeId          optional CLI resume ID
     * @param promptPrefix      optional upstream context prefix
     * @since 2026-12-20
     */
    public record PlanBuildOptions(
            DelegationWorktree allocatedWorktree,
            DelegationWorktree inspectWorktree,
            String resumeId,
            String promptPrefix) {

        private static final PlanBuildOptions EMPTY = new PlanBuildOptions(null, null, null, null);
    }
}
