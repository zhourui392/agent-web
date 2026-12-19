package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.orchestration.OrchestrationViewModels.McpToolResult;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.RoleAgentSummaryView;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.SpawnDelegationCommand;
import com.example.agentweb.app.orchestration.port.AllocateWorktreeRequest;
import com.example.agentweb.app.orchestration.port.CleanupWorktreeRequest;
import com.example.agentweb.app.orchestration.port.DelegationWorktreePort;
import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.mode.OrchestrationPolicy;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.AgentDelegationRepository;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import com.example.agentweb.domain.orchestration.DelegationWorktree;
import com.example.agentweb.domain.orchestration.DirtyWorkspaceException;
import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentRepository;
import com.example.agentweb.domain.subagent.SubAgentRevision;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Handles role eligibility inspection, budget reservation, worktree allocation,
 * and subprocess launch for {@code list_role_agents} and {@code spawn_role_agent}.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Service
public class OrchestrationSpawnService {

    private final AgentDelegationRepository delegationRepository;
    private final SubAgentRepository subAgentRepository;
    private final SubAgentSnapshotCodec snapshotCodec;
    private final OrchestrationCapacityGuard capacityGuard;
    private final DelegationWorktreePort worktreePort;
    private final DelegationWorktreeJsonCodec worktreeCodec;
    private final DelegationExecutionPlanFactory planFactory;
    private final DelegationStateStore stateStore;
    private final DelegationRuntimeCoordinator runtimeCoordinator;
    private final Clock clock;
    private final ConcurrentMap<String, Object> spawnLocks = new ConcurrentHashMap<>();

    /**
     * Constructs the spawn service using two focused dependency groups.
     *
     * @param catalog   role catalog, repository, and capacity dependencies
     * @param execution worktree, plan, state, and runtime dependencies
     * @param clock     wall clock
     */
    public OrchestrationSpawnService(CatalogDeps catalog, ExecutionDeps execution, Clock clock) {
        this.delegationRepository = catalog.delegationRepository;
        this.subAgentRepository = catalog.subAgentRepository;
        this.snapshotCodec = catalog.snapshotCodec;
        this.capacityGuard = catalog.capacityGuard;
        this.worktreePort = execution.worktreePort;
        this.worktreeCodec = execution.worktreeCodec;
        this.planFactory = execution.planFactory;
        this.stateStore = execution.stateStore;
        this.runtimeCoordinator = execution.runtimeCoordinator;
        this.clock = clock;
    }

    /**
     * Lists eligible published role agents and remaining budget for a lease.
     *
     * @param lease active run lease
     * @return MCP result with role list and budget
     */
    public McpToolResult listRoleAgents(OrchestrationLease lease) {
        List<RoleAgentSummaryView> roles = new ArrayList<>();
        for (SubAgentDefinition def : subAgentRepository.findAll()) {
            if (!isEligibleRole(def, lease)) {
                continue;
            }
            SubAgentRevision rev = def.getPublishedRevision();
            SubAgentDraftConfig config = rev.getConfiguration();
            roles.add(new RoleAgentSummaryView(
                    def.getId(), config.getMentionName(), config.getDisplayName(),
                    config.getDescription(), config.getWorkspaceAccess().name(), rev.getRevision()));
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("roles", roles);
        payload.put("budgetRemaining", remainingBudget(lease));
        return McpToolResult.ok(payload);
    }

    /**
     * Validates eligibility, idempotency, resume state, and budgets, then allocates
     * an isolated worktree (when needed) and launches the role subprocess.
     *
     * @param lease active run lease
     * @param cmd   spawn command
     * @return MCP tool result
     */
    public McpToolResult spawnRoleAgent(OrchestrationLease lease, SpawnDelegationCommand cmd) {
        if (isBlank(cmd.mentionName()) || isBlank(cmd.taskPrompt())) {
            return McpToolResult.error("INVALID_ARGUMENTS", "mention_name and task_prompt are required");
        }
        McpToolResult idempotent = findIdempotentResult(lease, cmd.clientRequestId());
        if (idempotent != null) {
            return idempotent;
        }
        SubAgentDefinition def = subAgentRepository.findByMentionName(cmd.mentionName().trim()).orElse(null);
        if (def == null || !isEligibleRole(def, lease)) {
            return McpToolResult.error("ROLE_UNAUTHORIZED", "Role agent is disabled, revoked, or not allowed");
        }
        ResumeTarget resumeTarget = resolveResumeTarget(lease, def, cmd.resumeDelegationId());
        if (resumeTarget.error() != null) {
            return resumeTarget.error();
        }
        return allocateAndLaunch(lease, def, cmd, resumeTarget);
    }

    private McpToolResult findIdempotentResult(OrchestrationLease lease, String clientRequestId) {
        if (isBlank(clientRequestId)) {
            return null;
        }
        Optional<AgentDelegation> existing = delegationRepository.findByClientRequestId(
                lease.getParentRunId(), clientRequestId.trim());
        return existing.map(del -> McpToolResult.ok(spawnResponse(lease, del))).orElse(null);
    }

    private McpToolResult allocateAndLaunch(OrchestrationLease lease,
                                            SubAgentDefinition def,
                                            SpawnDelegationCommand cmd,
                                            ResumeTarget resumeTarget) {
        OrchestrationCapacityGuard.Lease capacityLease;
        try {
            capacityLease = capacityGuard.tryAcquire();
        } catch (OrchestrationCapacityExceededException ex) {
            return McpToolResult.error("GLOBAL_CAPACITY_EXCEEDED", ex.getMessage());
        }
        BudgetReservation reservation = reservePending(lease, def, cmd, resumeTarget);
        if (reservation.error() != null) {
            capacityLease.close();
            return reservation.error();
        }
        return executeAllocatedLaunch(lease, cmd, resumeTarget, reservation.delegation(), capacityLease);
    }

    private McpToolResult executeAllocatedLaunch(OrchestrationLease lease,
                                                 SpawnDelegationCommand cmd,
                                                 ResumeTarget resumeTarget,
                                                 AgentDelegation pending,
                                                 OrchestrationCapacityGuard.Lease capacityLease) {
        DelegationWorktree allocated = null;
        boolean newlyAllocated = false;
        try {
            if (pending.getWorkspaceMode() == DelegationWorkspaceMode.ISOLATED_WRITE) {
                allocated = resumeTarget.worktree() != null
                        ? resumeTarget.worktree()
                        : allocateWriteWorktree(lease, pending.getId(), cmd);
                newlyAllocated = resumeTarget.worktree() == null;
                pending = stateStore.bindWorktree(pending.getId(), allocated);
            }
            AgentExecutionPlan childPlan = planFactory.create(
                    lease, pending, allocated, resumeTarget.resumeId());
            AgentDelegation running = runtimeCoordinator.launch(lease, pending, childPlan, capacityLease);
            return McpToolResult.ok(spawnResponse(lease, running));
        } catch (DirtyWorkspaceException ex) {
            capacityLease.close();
            stateStore.completeFailed(pending.getId(), "DIRTY_WORKSPACE", ex.getMessage());
            return McpToolResult.error("DIRTY_WORKSPACE", ex.getMessage(),
                    Map.of("dirtyRepos", ex.getDirtyRepos(), "details", ex.getDetails()));
        } catch (RuntimeException ex) {
            capacityLease.close();
            cleanupAllocatedOnFailure(lease, allocated, newlyAllocated);
            stateStore.completeFailed(pending.getId(), "DELEGATION_LAUNCH_FAILED", ex.getMessage());
            return McpToolResult.error("DELEGATION_LAUNCH_FAILED", ex.getMessage());
        }
    }

    private DelegationWorktree allocateWriteWorktree(OrchestrationLease lease,
                                                     String delegationId,
                                                     SpawnDelegationCommand cmd) {
        return worktreePort.allocate(AllocateWorktreeRequest.builder()
                .userId(lease.getUserId())
                .workingDir(lease.getWorkingDir())
                .runId(lease.getParentRunId())
                .delegationId(delegationId)
                .targetRepos(cmd.targetRepos())
                .includeDirtyBaseline(cmd.includeDirtyBaseline())
                .build());
    }

    private void cleanupAllocatedOnFailure(OrchestrationLease lease,
                                           DelegationWorktree allocated,
                                           boolean newlyAllocated) {
        if (newlyAllocated && allocated != null) {
            worktreePort.cleanup(new CleanupWorktreeRequest(
                    lease.getUserId(), lease.getWorkingDir(), allocated));
        }
    }

    private BudgetReservation reservePending(OrchestrationLease lease,
                                             SubAgentDefinition def,
                                             SpawnDelegationCommand cmd,
                                             ResumeTarget resumeTarget) {
        Object lock = spawnLocks.computeIfAbsent(lease.getParentRunId(), ignored -> new Object());
        synchronized (lock) {
            List<AgentDelegation> existing = delegationRepository.findByParentRunId(lease.getParentRunId());
            OrchestrationPolicy policy = lease.getPolicy();
            long activeCount = existing.stream().filter(d -> d.getStatus().isActive()).count();
            if (existing.size() >= policy.getMaxTotalDelegations()) {
                return new BudgetReservation(null, McpToolResult.error(
                        "TOTAL_BUDGET_EXCEEDED", "Total delegation limit reached"));
            }
            if (activeCount >= policy.getMaxConcurrentDelegations()) {
                return new BudgetReservation(null, McpToolResult.error(
                        "CONCURRENCY_LIMIT_EXCEEDED", "Concurrent delegation limit reached"));
            }
            AgentDelegation created = buildPending(lease, def, cmd, resumeTarget, existing.size() + 1);
            return new BudgetReservation(stateStore.createPending(created), null);
        }
    }

    private AgentDelegation buildPending(OrchestrationLease lease,
                                         SubAgentDefinition def,
                                         SpawnDelegationCommand cmd,
                                         ResumeTarget resumeTarget,
                                         int sequenceNo) {
        SubAgentRevision rev = def.getPublishedRevision();
        SubAgentDraftConfig config = rev.getConfiguration();
        String snapshotJson = snapshotCodec.writeSnapshot(
                def.getId(), rev.getRevision(), config.getMentionName(), config.getDisplayName(), config);
        DelegationWorkspaceMode mode = DelegationWorkspaceMode.fromWorkspaceAccess(config.getWorkspaceAccess());
        return AgentDelegation.create(AgentDelegation.DelegationState.builder()
                .id(UUID.randomUUID().toString())
                .parentRunId(lease.getParentRunId())
                .agentId(def.getId())
                .revision(rev.getRevision())
                .sequenceNo(sequenceNo)
                .clientRequestId(cmd.clientRequestId())
                .resumedFromId(resumeTarget.sourceId())
                .taskPrompt(cmd.taskPrompt())
                .workspaceMode(mode)
                .snapshotJson(snapshotJson)
                .createdAt(clock.instant())
                .build());
    }

    private ResumeTarget resolveResumeTarget(OrchestrationLease lease,
                                             SubAgentDefinition def,
                                             String resumeDelegationId) {
        if (isBlank(resumeDelegationId)) {
            return new ResumeTarget(null, null, null, null);
        }
        AgentDelegation source = delegationRepository.findById(resumeDelegationId.trim())
                .filter(d -> d.getParentRunId().equals(lease.getParentRunId()))
                .orElse(null);
        if (source == null || !source.getAgentId().equals(def.getId())) {
            return new ResumeTarget(null, null, null,
                    McpToolResult.error("RESUME_TARGET_INVALID", "Source delegation not found or role mismatch"));
        }
        try {
            source.requireResumable();
        } catch (IllegalStateException ex) {
            return new ResumeTarget(null, null, null,
                    McpToolResult.error("RESUME_NOT_ALLOWED", ex.getMessage()));
        }
        return new ResumeTarget(source.getId(), source.getResumeId(),
                worktreeCodec.readWorktree(source.getWorktreeJson()), null);
    }

    private boolean isEligibleRole(SubAgentDefinition def, OrchestrationLease lease) {
        return def.isAvailableTo(lease.getUserId()) && lease.getPolicy().isRoleAllowed(def.getId());
    }

    private Map<String, Object> remainingBudget(OrchestrationLease lease) {
        List<AgentDelegation> existing = delegationRepository.findByParentRunId(lease.getParentRunId());
        long active = existing.stream().filter(d -> d.getStatus().isActive()).count();
        Map<String, Object> budget = new LinkedHashMap<>();
        budget.put("concurrentRemaining", Math.max(0, lease.getPolicy().getMaxConcurrentDelegations() - active));
        budget.put("totalRemaining", Math.max(0, lease.getPolicy().getMaxTotalDelegations() - existing.size()));
        return budget;
    }

    private Map<String, Object> spawnResponse(OrchestrationLease lease, AgentDelegation del) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("delegationId", del.getId());
        map.put("status", del.getStatus().name());
        map.put("workspaceMode", del.getWorkspaceMode().name());
        map.put("worktree", worktreeCodec.readWorktree(del.getWorktreeJson()));
        map.put("budgetRemaining", remainingBudget(lease));
        return map;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * Catalog, repository, and capacity dependency group.
     *
     * @since 2026-12-19
     */
    @org.springframework.stereotype.Component
    public static class CatalogDeps {

        private final AgentDelegationRepository delegationRepository;
        private final SubAgentRepository subAgentRepository;
        private final SubAgentSnapshotCodec snapshotCodec;
        private final OrchestrationCapacityGuard capacityGuard;

        /**
         * Constructs the catalog dependency group.
         *
         * @param delegationRepository delegation repository
         * @param subAgentRepository   sub-agent repository
         * @param snapshotCodec        role snapshot codec
         * @param capacityGuard        global subprocess capacity guard
         */
        public CatalogDeps(AgentDelegationRepository delegationRepository,
                           SubAgentRepository subAgentRepository,
                           SubAgentSnapshotCodec snapshotCodec,
                           OrchestrationCapacityGuard capacityGuard) {
            this.delegationRepository = delegationRepository;
            this.subAgentRepository = subAgentRepository;
            this.snapshotCodec = snapshotCodec;
            this.capacityGuard = capacityGuard;
        }
    }

    /**
     * Worktree, plan, state, and runtime dependency group.
     *
     * @since 2026-12-19
     */
    @org.springframework.stereotype.Component
    public static class ExecutionDeps {

        private final DelegationWorktreePort worktreePort;
        private final DelegationWorktreeJsonCodec worktreeCodec;
        private final DelegationExecutionPlanFactory planFactory;
        private final DelegationStateStore stateStore;
        private final DelegationRuntimeCoordinator runtimeCoordinator;

        /**
         * Constructs the execution dependency group.
         *
         * @param worktreePort       Git worktree port
         * @param worktreeCodec      worktree JSON codec
         * @param planFactory        child execution plan factory
         * @param stateStore         transactional state store
         * @param runtimeCoordinator live runtime coordinator
         */
        public ExecutionDeps(DelegationWorktreePort worktreePort,
                             DelegationWorktreeJsonCodec worktreeCodec,
                             DelegationExecutionPlanFactory planFactory,
                             DelegationStateStore stateStore,
                             DelegationRuntimeCoordinator runtimeCoordinator) {
            this.worktreePort = worktreePort;
            this.worktreeCodec = worktreeCodec;
            this.planFactory = planFactory;
            this.stateStore = stateStore;
            this.runtimeCoordinator = runtimeCoordinator;
        }
    }

    /**
     * Resolved follow-up target metadata.
     *
     * @param sourceId source delegation ID
     * @param resumeId CLI resume/session ID
     * @param worktree reused isolated worktree
     * @param error    validation error if not resumable
     * @since 2026-12-19
     */
    private record ResumeTarget(String sourceId,
                                String resumeId,
                                DelegationWorktree worktree,
                                McpToolResult error) {
    }

    /**
     * Budget reservation outcome.
     *
     * @param delegation persisted pending delegation
     * @param error      budget error if denied
     * @since 2026-12-19
     */
    private record BudgetReservation(AgentDelegation delegation, McpToolResult error) {
    }
}
