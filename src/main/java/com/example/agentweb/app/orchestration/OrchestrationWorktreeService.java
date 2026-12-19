package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.orchestration.OrchestrationViewModels.DelegationWorktreeActionView;
import com.example.agentweb.app.orchestration.port.CleanupOutcome;
import com.example.agentweb.app.orchestration.port.CleanupWorktreeRequest;
import com.example.agentweb.app.orchestration.port.DelegationDiffDetail;
import com.example.agentweb.app.orchestration.port.DelegationWorktreePort;
import com.example.agentweb.app.orchestration.port.DiffDetailRequest;
import com.example.agentweb.app.orchestration.port.IntegrateWorktreeRequest;
import com.example.agentweb.app.orchestration.port.IntegrationOutcome;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.DelegationCleanupStatus;
import com.example.agentweb.domain.orchestration.DelegationMergeStrategy;
import com.example.agentweb.domain.orchestration.DelegationWorktree;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Coordinates diff inspection, serial conflict-checked integration, and safe
 * cleanup for isolated delegation worktrees outside DB transactions.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Service
public class OrchestrationWorktreeService {

    private static final int DEFAULT_DETAIL_DIFF_BYTES = 32768;

    private final DelegationWorktreePort worktreePort;
    private final DelegationWorktreeJsonCodec worktreeCodec;
    private final DelegationStateStore stateStore;

    /**
     * Constructs the worktree coordination service.
     *
     * @param worktreePort  Git worktree port
     * @param worktreeCodec worktree JSON codec
     * @param stateStore    transactional state store
     */
    public OrchestrationWorktreeService(DelegationWorktreePort worktreePort,
                                        DelegationWorktreeJsonCodec worktreeCodec,
                                        DelegationStateStore stateStore) {
        this.worktreePort = worktreePort;
        this.worktreeCodec = worktreeCodec;
        this.stateStore = stateStore;
    }

    /**
     * Deserializes a delegation's worktree metadata JSON.
     *
     * @param worktreeJson stored worktree JSON, may be {@code null}
     * @return deserialized worktree or {@code null}
     */
    public DelegationWorktree readWorktree(String worktreeJson) {
        return worktreeCodec.readWorktree(worktreeJson);
    }

    /**
     * Reads diff detail if the delegation has an active isolated worktree.
     *
     * @param delegation  target delegation
     * @param repoRelPath optional relative repository path
     * @param filePath    optional relative file path filter
     * @return diff detail or {@code null} when no active worktree exists
     */
    public DelegationDiffDetail diffDetailIfActive(AgentDelegation delegation,
                                                   String repoRelPath,
                                                   String filePath) {
        DelegationWorktree worktree = worktreeCodec.readWorktree(delegation.getWorktreeJson());
        if (worktree == null || worktree.getCleanupStatus() != DelegationCleanupStatus.ACTIVE) {
            return null;
        }
        return worktreePort.diffDetail(
                new DiffDetailRequest(worktree, repoRelPath, filePath, DEFAULT_DETAIL_DIFF_BYTES));
    }

    /**
     * Integrates a terminal delegation's isolated worktree into the main workspace branch.
     *
     * @param delegation target delegation
     * @param userId     owning user ID
     * @param workingDir main workspace path
     * @param strategy   merge strategy
     * @return action result view
     */
    public DelegationWorktreeActionView integrate(AgentDelegation delegation,
                                                  String userId,
                                                  String workingDir,
                                                  DelegationMergeStrategy strategy) {
        DelegationWorktree worktree = requireActiveWorktree(delegation);
        IntegrationOutcome outcome = worktreePort.integrate(
                new IntegrateWorktreeRequest(userId, workingDir, worktree, strategy));
        AgentDelegation updated = stateStore.recordIntegrationOutcome(delegation.getId(), outcome);
        return new DelegationWorktreeActionView(
                updated.getId(), updated.getIntegrationStatus().name(),
                updated.getCleanupStatus().name(), outcome.conflictFiles(), outcome.message());
    }

    /**
     * Safely removes a terminal delegation's isolated worktree and private refs.
     *
     * @param delegation target delegation
     * @param userId     owning user ID
     * @param workingDir main workspace path
     * @return action result view
     */
    public DelegationWorktreeActionView cleanup(AgentDelegation delegation,
                                                String userId,
                                                String workingDir) {
        DelegationWorktree worktree = requireActiveWorktree(delegation);
        CleanupOutcome outcome = worktreePort.cleanup(
                new CleanupWorktreeRequest(userId, workingDir, worktree));
        AgentDelegation updated = stateStore.recordCleanupOutcome(
                delegation.getId(), outcome.cleanupStatus(), outcome.message());
        return new DelegationWorktreeActionView(
                updated.getId(), updated.getIntegrationStatus().name(),
                updated.getCleanupStatus().name(), List.of(), outcome.message());
    }

    private DelegationWorktree requireActiveWorktree(AgentDelegation delegation) {
        DelegationWorktree worktree = worktreeCodec.readWorktree(delegation.getWorktreeJson());
        if (worktree == null) {
            throw new IllegalStateException("Delegation has no isolated worktree");
        }
        if (delegation.getStatus().isActive()) {
            throw new IllegalStateException("Cannot modify worktree while delegation is still active");
        }
        return worktree;
    }
}
