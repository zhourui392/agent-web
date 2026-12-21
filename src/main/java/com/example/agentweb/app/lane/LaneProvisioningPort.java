package com.example.agentweb.app.lane;

import com.example.agentweb.app.lane.LaneModels.AllocateLaneRequest;
import com.example.agentweb.app.lane.LaneModels.AllocateUnitWorktreeRequest;
import com.example.agentweb.app.lane.LaneModels.CleanupUnitWorktreeRequest;
import com.example.agentweb.app.lane.LaneModels.IntegrateUnitWorktreeRequest;
import com.example.agentweb.app.lane.LaneModels.LaneMergeToBaseResult;
import com.example.agentweb.app.lane.LaneModels.SecondaryUnitWorktree;
import com.example.agentweb.app.lane.LaneModels.UnitMergeResult;
import com.example.agentweb.domain.lane.LaneWorkspace;

import java.util.List;
import java.util.Map;

/**
 * Public application port exposed by the {@code lane} bounded context to orchestration.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public interface LaneProvisioningPort {

    /**
     * Allocates a slot, {@code vibe-tag}, offset ports, and multi-repository integration worktrees.
     *
     * @param request allocation request
     * @return activated lane workspace
     */
    LaneWorkspace allocateLane(AllocateLaneRequest request);

    /**
     * Renders {@code shellEnv} variables for a service running inside the given lane.
     *
     * @param lane      active lane workspace
     * @param serviceId target service ID
     * @return rendered environment map (keys referencing absent ports are omitted)
     */
    Map<String, String> renderShellEnv(LaneWorkspace lane, String serviceId);

    /**
     * Allocates a short-lived secondary unit worktree branched from the lane integration HEAD.
     *
     * @param request unit allocation request
     * @return secondary unit worktree descriptor
     */
    SecondaryUnitWorktree allocateUnitWorktree(AllocateUnitWorktreeRequest request);

    /**
     * Merges a secondary unit worktree back into its lane integration branch ONLY.
     *
     * @param request unit integration request
     * @return merge outcome
     */
    UnitMergeResult integrateUnitWorktree(IntegrateUnitWorktreeRequest request);

    /**
     * Removes a secondary unit worktree and its temporary branch.
     *
     * @param request cleanup request
     */
    void cleanupUnitWorktree(CleanupUnitWorktreeRequest request);

    /**
     * Sequentially merges a lane's integration branches into main base branches using {@code --no-ff} with NO push.
     *
     * @param laneId      target lane ID
     * @param actorUserId requesting user ID
     * @param isAdmin     whether caller holds ADMIN role
     * @return per-repository merge results
     */
    List<LaneMergeToBaseResult> mergeLaneToBase(String laneId, String actorUserId, boolean isAdmin);

    /**
     * Releases a lane's disk worktrees and frees its slot (preserving {@code feature/<laneSlug>} branches).
     *
     * @param laneId      target lane ID
     * @param actorUserId requesting user ID
     * @param isAdmin     whether caller holds ADMIN role
     * @param force       allow releasing non-ACTIVE or dirty worktrees (ADMIN only)
     * @return released lane workspace
     */
    LaneWorkspace releaseLane(String laneId, String actorUserId, boolean isAdmin, boolean force);

    /**
     * Detects overlapping file footprints between a candidate plan and active lanes.
     *
     * @param excludePlanId        plan ID to exclude from self-collision
     * @param candidateFootprint   candidate glob/prefix/path entries
     * @param activePlanFootprints map of active {@code planId -> fileFootprint}
     * @return human-readable conflict warnings
     */
    List<String> detectFileFootprintConflicts(String excludePlanId,
                                              List<String> candidateFootprint,
                                              Map<String, List<String>> activePlanFootprints);
}
