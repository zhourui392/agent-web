package com.example.agentweb.domain.lane;

import java.util.List;
import java.util.Optional;

/**
 * Write-side repository port for {@link LaneWorkspace} aggregates and their repo worktrees.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public interface LaneWorkspaceRepository {

    /**
     * Inserts a new lane workspace row, enforcing active slot/tag/plan uniqueness.
     *
     * @param lane workspace to insert
     * @throws LaneSlotConflictException when slot, vibe-tag, or plan collides with an active lane
     */
    void save(LaneWorkspace lane);

    /**
     * Updates an existing lane workspace with optimistic locking and replaces its repo rows when active.
     *
     * @param lane workspace to persist
     */
    void update(LaneWorkspace lane);

    /**
     * Finds a lane workspace (with its repo worktrees) by lane ID.
     *
     * @param laneId lane ID
     * @return matching lane if present
     */
    Optional<LaneWorkspace> findById(String laneId);

    /**
     * Finds the active (non-terminal) lane bound to a plan ID.
     *
     * @param planId orchestration plan ID
     * @return active lane if present
     */
    Optional<LaneWorkspace> findActiveByPlanId(String planId);

    /**
     * Lists all active (non-terminal) lanes ordered by slot ascending.
     *
     * @return active lanes with their repo worktrees
     */
    List<LaneWorkspace> findActive();

    /**
     * Returns all slot numbers currently occupied by non-terminal lanes.
     *
     * @return occupied slots
     */
    List<Integer> findActiveSlots();
}
