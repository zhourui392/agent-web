package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.chatrun.ChatRunOrchestrationHook;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.DelegationView;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.DelegationWorktreeActionView;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.McpToolResult;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.SpawnDelegationCommand;
import com.example.agentweb.app.orchestration.port.DelegationDiffDetail;
import com.example.agentweb.app.orchestration.port.OrchestrationLeasePort;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.chat.ChatSession;
import com.example.agentweb.domain.chat.SessionRepository;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.mode.OrchestrationPolicy;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.DelegationMergeStrategy;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Facade application service exposing the 7 internal MCP orchestration tools,
 * user-facing delegation REST operations, and parent run cancellation hooks.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Service
public class OrchestrationAppService implements ChatRunOrchestrationHook {

    private final OrchestrationSpawnService spawnService;
    private final OrchestrationWorktreeService worktreeService;
    private final DelegationStateStore stateStore;
    private final DelegationRuntimeCoordinator runtimeCoordinator;
    private final SupportDeps support;

    /**
     * Constructs the orchestration application service facade.
     *
     * @param spawnService       role listing and spawn service
     * @param worktreeService    diff, integrate, and cleanup service
     * @param stateStore         transactional state store
     * @param runtimeCoordinator live runtime coordinator
     * @param support            auth, lease, and snapshot dependencies
     */
    public OrchestrationAppService(OrchestrationSpawnService spawnService,
                                   OrchestrationWorktreeService worktreeService,
                                   DelegationStateStore stateStore,
                                   DelegationRuntimeCoordinator runtimeCoordinator,
                                   SupportDeps support) {
        this.spawnService = spawnService;
        this.worktreeService = worktreeService;
        this.stateStore = stateStore;
        this.runtimeCoordinator = runtimeCoordinator;
        this.support = support;
    }

    /**
     * Implements MCP tool {@code list_role_agents}.
     *
     * @param lease active run lease
     * @return authorized role summaries and remaining budget
     */
    public McpToolResult listRoleAgents(OrchestrationLease lease) {
        return spawnService.listRoleAgents(lease);
    }

    /**
     * Implements MCP tool {@code spawn_role_agent}.
     *
     * @param lease active run lease
     * @param cmd   spawn command arguments
     * @return created delegation metadata or structured error
     */
    public McpToolResult spawnRoleAgent(OrchestrationLease lease, SpawnDelegationCommand cmd) {
        return spawnService.spawnRoleAgent(lease, cmd);
    }

    /**
     * Implements MCP tool {@code wait_delegations}.
     *
     * @param lease          active run lease
     * @param delegationIds  target delegation IDs
     * @param mode           {@code ANY} or {@code ALL}
     * @param timeoutSeconds bounded wait timeout in seconds
     * @return current states of the waited delegations
     */
    public McpToolResult waitDelegations(OrchestrationLease lease,
                                         List<String> delegationIds,
                                         String mode,
                                         int timeoutSeconds) {
        List<String> ownedIds = new ArrayList<>();
        if (delegationIds != null) {
            for (String id : delegationIds) {
                AgentDelegation del = findOwned(lease.getParentRunId(), id);
                if (del != null) {
                    ownedIds.add(del.getId());
                }
            }
        }
        boolean completed = runtimeCoordinator.await(ownedIds, mode, timeoutSeconds);
        List<DelegationView> views = new ArrayList<>();
        for (String id : ownedIds) {
            stateStore.findById(id).ifPresent(del -> views.add(toView(del)));
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("completed", completed);
        payload.put("delegations", views);
        return McpToolResult.ok(payload);
    }

    /**
     * Implements MCP tool {@code get_delegation_detail}.
     *
     * @param lease        active run lease
     * @param delegationId delegation ID
     * @param repoRelPath  optional relative repository path for diff detail
     * @param filePath     optional relative file path filter
     * @return full delegation view and optional diff detail
     */
    public McpToolResult getDelegationDetail(OrchestrationLease lease,
                                             String delegationId,
                                             String repoRelPath,
                                             String filePath) {
        AgentDelegation del = findOwned(lease.getParentRunId(), delegationId);
        if (del == null) {
            return McpToolResult.error("DELEGATION_NOT_FOUND", "Delegation not found in this run");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("delegation", toView(del));
        DelegationDiffDetail diff = worktreeService.diffDetailIfActive(del, repoRelPath, filePath);
        if (diff != null) {
            payload.put("diff", diff);
        }
        return McpToolResult.ok(payload);
    }

    /**
     * Implements MCP tool {@code stop_delegation}.
     *
     * @param lease        active run lease
     * @param delegationId delegation ID
     * @return updated delegation status
     */
    public McpToolResult stopDelegation(OrchestrationLease lease, String delegationId) {
        AgentDelegation del = findOwned(lease.getParentRunId(), delegationId);
        if (del == null) {
            return McpToolResult.error("DELEGATION_NOT_FOUND", "Delegation not found in this run");
        }
        AgentDelegation updated = stateStore.requestStop(del.getId());
        runtimeCoordinator.stopRunning(del.getId());
        return McpToolResult.ok(Map.of("delegationId", updated.getId(), "status", updated.getStatus().name()));
    }

    /**
     * Implements MCP tool {@code integrate_delegation}.
     *
     * @param lease        active run lease
     * @param delegationId delegation ID
     * @param rawStrategy  optional merge strategy string
     * @return integration outcome or structured conflict/policy error
     */
    public McpToolResult integrateDelegation(OrchestrationLease lease,
                                             String delegationId,
                                             String rawStrategy) {
        if (lease.getPolicy().getIntegrationMode() == OrchestrationPolicy.IntegrationMode.MANUAL_REVIEW) {
            return McpToolResult.error(
                    "MANUAL_REVIEW_REQUIRED",
                    "Integration mode is MANUAL_REVIEW; user must confirm integration from UI");
        }
        AgentDelegation del = findOwned(lease.getParentRunId(), delegationId);
        if (del == null) {
            return McpToolResult.error("DELEGATION_NOT_FOUND", "Delegation not found in this run");
        }
        DelegationMergeStrategy strategy = DelegationMergeStrategy.parseOrDefault(rawStrategy);
        DelegationWorktreeActionView action = worktreeService.integrate(
                del, lease.getUserId(), lease.getWorkingDir(), strategy);
        Map<String, Object> payload = actionPayload(action);
        return "CONFLICT".equals(action.integrationStatus())
                ? McpToolResult.error("MERGE_CONFLICT", action.message(), payload)
                : McpToolResult.ok(payload);
    }

    /**
     * Implements MCP tool {@code cleanup_delegation_worktree}.
     *
     * @param lease        active run lease
     * @param delegationId delegation ID
     * @return cleanup status payload
     */
    public McpToolResult cleanupDelegationWorktree(OrchestrationLease lease, String delegationId) {
        AgentDelegation del = findOwned(lease.getParentRunId(), delegationId);
        if (del == null) {
            return McpToolResult.error("DELEGATION_NOT_FOUND", "Delegation not found in this run");
        }
        DelegationWorktreeActionView action = worktreeService.cleanup(
                del, lease.getUserId(), lease.getWorkingDir());
        return McpToolResult.ok(actionPayload(action));
    }

    /**
     * Lists delegations for an authenticated user's run.
     *
     * @param runId parent ChatRun ID
     * @return delegation views ordered by sequence number
     */
    public List<DelegationView> listDelegationsForUser(String runId) {
        requireAuthorizedSession(runId);
        List<DelegationView> views = new ArrayList<>();
        for (AgentDelegation del : stateStore.findByParentRunId(runId)) {
            views.add(toView(del));
        }
        return views;
    }

    /**
     * Stops one delegation owned by the authenticated user.
     *
     * @param runId        parent ChatRun ID
     * @param delegationId delegation ID
     * @return updated delegation view
     */
    public DelegationView stopDelegationForUser(String runId, String delegationId) {
        requireAuthorizedSession(runId);
        AgentDelegation del = requireOwned(runId, delegationId);
        AgentDelegation updated = stateStore.requestStop(del.getId());
        runtimeCoordinator.stopRunning(del.getId());
        return toView(updated);
    }

    /**
     * Manually integrates a delegation worktree for the authenticated user.
     *
     * @param runId        parent ChatRun ID
     * @param delegationId delegation ID
     * @param rawStrategy  optional merge strategy string
     * @return worktree action result
     */
    public DelegationWorktreeActionView integrateDelegationForUser(String runId,
                                                                   String delegationId,
                                                                   String rawStrategy) {
        ChatSession session = requireAuthorizedSession(runId);
        AgentDelegation del = requireOwned(runId, delegationId);
        return worktreeService.integrate(
                del, session.getUserId(), session.getWorkingDir(),
                DelegationMergeStrategy.parseOrDefault(rawStrategy));
    }

    /**
     * Manually cleans up a delegation worktree for the authenticated user.
     *
     * @param runId        parent ChatRun ID
     * @param delegationId delegation ID
     * @return worktree action result
     */
    public DelegationWorktreeActionView cleanupDelegationWorktreeForUser(String runId,
                                                                         String delegationId) {
        ChatSession session = requireAuthorizedSession(runId);
        AgentDelegation del = requireOwned(runId, delegationId);
        return worktreeService.cleanup(del, session.getUserId(), session.getWorkingDir());
    }

    @Override
    public void revokeLeaseImmediately(String parentRunId) {
        support.leasePort.revokeByRun(parentRunId);
    }

    @Override
    public void onParentStopRequested(String parentRunId) {
        support.leasePort.revokeByRun(parentRunId);
        runtimeCoordinator.stopAllForParent(parentRunId);
    }

    @Override
    public void onParentTerminal(String parentRunId) {
        support.leasePort.revokeByRun(parentRunId);
        runtimeCoordinator.stopAllForParent(parentRunId);
    }

    private Map<String, Object> actionPayload(DelegationWorktreeActionView action) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("delegationId", action.delegationId());
        payload.put("integrationStatus", action.integrationStatus());
        payload.put("cleanupStatus", action.cleanupStatus());
        payload.put("conflictFiles", action.conflictFiles());
        payload.put("message", action.message());
        return payload;
    }

    private AgentDelegation findOwned(String parentRunId, String delegationId) {
        if (delegationId == null || delegationId.trim().isEmpty()) {
            return null;
        }
        return stateStore.findById(delegationId.trim())
                .filter(d -> d.getParentRunId().equals(parentRunId))
                .orElse(null);
    }

    private AgentDelegation requireOwned(String runId, String delegationId) {
        AgentDelegation del = findOwned(runId, delegationId);
        if (del == null) {
            throw new IllegalArgumentException("Delegation not found in run");
        }
        return del;
    }

    private ChatSession requireAuthorizedSession(String runId) {
        ChatRun run = support.runRepository.findById(ChatRunId.of(runId))
                .orElseThrow(() -> new IllegalArgumentException("Chat run is unavailable"));
        ChatSession session = support.sessionRepository.findById(run.getSessionId());
        String currentUserId = support.currentUserProvider.currentUserId();
        if (session == null || session.getUserId() == null || currentUserId == null
                || !session.getUserId().equals(currentUserId)) {
            throw new IllegalArgumentException("Chat run is unavailable");
        }
        return session;
    }

    private DelegationView toView(AgentDelegation del) {
        SubAgentSnapshotCodec.ExecutionSnapshot snapshot =
                support.snapshotCodec.readSnapshot(del.getSnapshotJson());
        return DelegationView.builder()
                .delegationId(del.getId())
                .agentId(del.getAgentId())
                .mentionName(snapshot.mentionName())
                .displayName(snapshot.displayName())
                .revision(del.getRevision())
                .sequenceNo(del.getSequenceNo())
                .resumedFromId(del.getResumedFromId())
                .workspaceMode(del.getWorkspaceMode().name())
                .status(del.getStatus().name())
                .output(del.getOutputText())
                .worktree(worktreeService.readWorktree(del.getWorktreeJson()))
                .integrationStatus(del.getIntegrationStatus().name())
                .cleanupStatus(del.getCleanupStatus().name())
                .failureCode(del.getFailureCode())
                .publicError(del.getPublicError())
                .createdAt(del.getCreatedAt())
                .startedAt(del.getStartedAt())
                .finishedAt(del.getFinishedAt())
                .build();
    }

    /**
     * Auth, lease, and snapshot dependency group.
     *
     * @since 2026-12-19
     */
    @org.springframework.stereotype.Component
    public static class SupportDeps {

        private final ChatRunRepository runRepository;
        private final SessionRepository sessionRepository;
        private final CurrentUserProvider currentUserProvider;
        private final OrchestrationLeasePort leasePort;
        private final SubAgentSnapshotCodec snapshotCodec;

        /**
         * Constructs the support dependency group.
         *
         * @param runRepository       chat run repository
         * @param sessionRepository   chat session repository
         * @param currentUserProvider authenticated user provider
         * @param leasePort           orchestration lease store
         * @param snapshotCodec       role snapshot codec
         */
        public SupportDeps(ChatRunRepository runRepository,
                           SessionRepository sessionRepository,
                           CurrentUserProvider currentUserProvider,
                           OrchestrationLeasePort leasePort,
                           SubAgentSnapshotCodec snapshotCodec) {
            this.runRepository = runRepository;
            this.sessionRepository = sessionRepository;
            this.currentUserProvider = currentUserProvider;
            this.leasePort = leasePort;
            this.snapshotCodec = snapshotCodec;
        }
    }
}
