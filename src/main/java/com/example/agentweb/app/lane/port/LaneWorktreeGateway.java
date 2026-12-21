package com.example.agentweb.app.lane.port;

import com.example.agentweb.app.lane.LaneModels.LaneMergeToBaseResult;
import com.example.agentweb.app.lane.LaneModels.SecondaryUnitWorktree;
import com.example.agentweb.app.lane.LaneModels.UnitMergeResult;
import com.example.agentweb.domain.lane.LaneRepoWorktree;
import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.lane.LaneWorkspace;

import java.util.List;
import java.util.Map;

/**
 * Git and filesystem gateway for native multi-repository Lane worktrees and secondary unit trees.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public interface LaneWorktreeGateway {

    /**
     * Creates lane integration worktrees and writes env files.
     * Rolls back all created worktrees and branches on any failure.
     *
     * @param command provisioning parameters
     * @return provisioned repo worktree descriptors
     */
    List<LaneRepoWorktree> provisionLaneWorktrees(ProvisionLaneWorktreesCommand command);

    /**
     * Cuts a short-lived secondary unit worktree from the lane integration branch HEAD.
     *
     * @param command allocation request
     * @return secondary unit worktree descriptor
     */
    SecondaryUnitWorktree allocateSecondaryUnitWorktree(AllocateUnitCommand command);

    /**
     * Merges a secondary unit worktree back into its lane integration branch ONLY (never main workspace).
     *
     * @param command integration request
     * @return merge outcome
     */
    UnitMergeResult integrateUnitIntoLane(IntegrateUnitCommand command);

    /**
     * Removes a secondary unit worktree and its temporary branch.
     *
     * @param command cleanup request
     */
    void cleanupSecondaryUnitWorktree(CleanupUnitCommand command);

    /**
     * Sequentially merges each lane repository into its base branch using {@code --no-ff} with NO push.
     *
     * @param lane        target lane
     * @param actorUserId user triggering the merge
     * @return per-repository merge results
     */
    List<LaneMergeToBaseResult> mergeLaneToBase(LaneWorkspace lane, String actorUserId);

    /**
     * Removes disk worktrees for a lane while preserving integration branches.
     *
     * @param lane  target lane
     * @param force allow removing dirty worktrees
     * @return warning messages, empty on clean release
     */
    List<String> releaseLaneWorktrees(LaneWorkspace lane, boolean force);

    /**
     * Command for provisioning all repository worktrees of a lane.
     *
     * @param lane           reserved lane aggregate
     * @param targets        resolved repo/service targets
     * @param allocatedPorts offset ports keyed by service ID
     * @author zhourui
     * @since 2026-12-20
     */
    record ProvisionLaneWorktreesCommand(LaneWorkspace lane,
                                         List<LaneRepoTarget> targets,
                                         Map<String, Integer> allocatedPorts) {
    }

    /**
     * Single repository target participating in a lane.
     *
     * @param serviceId     service ID or single-repo fallback identifier
     * @param repoPath      validated absolute main repository path
     * @param baseBranch    base branch or ref for cutting the integration branch
     * @param profile       optional registered service profile
     * @param allocatedPort optional offset port
     * @author zhourui
     * @since 2026-12-20
     */
    record LaneRepoTarget(String serviceId,
                          String repoPath,
                          String baseBranch,
                          LaneServiceProfile profile,
                          Integer allocatedPort) {
    }

    /**
     * Command to allocate a secondary unit worktree off a lane integration branch.
     *
     * @param lane      owning active lane
     * @param repo      target lane repo worktree
     * @param unitId    task unit identifier
     * @param attemptNo execution attempt number
     * @author zhourui
     * @since 2026-12-20
     */
    record AllocateUnitCommand(LaneWorkspace lane, LaneRepoWorktree repo, String unitId, int attemptNo) {
    }

    /**
     * Command to merge a secondary unit worktree back into its lane integration branch.
     *
     * @param lane          owning active lane
     * @param repo          target lane repo worktree
     * @param unitWorktree  secondary unit worktree to merge
     * @param commitMessage merge/snapshot commit message
     * @param actorUserId   acting user ID for Git commit identity only
     * @author zhourui
     * @since 2026-12-20
     */
    record IntegrateUnitCommand(LaneWorkspace lane,
                                LaneRepoWorktree repo,
                                SecondaryUnitWorktree unitWorktree,
                                String commitMessage,
                                String actorUserId) {
    }

    /**
     * Command to remove a secondary unit worktree.
     *
     * @param lane         owning lane
     * @param repo         target lane repo worktree
     * @param unitWorktree secondary unit worktree to delete
     * @author zhourui
     * @since 2026-12-20
     */
    record CleanupUnitCommand(LaneWorkspace lane, LaneRepoWorktree repo, SecondaryUnitWorktree unitWorktree) {
    }
}
