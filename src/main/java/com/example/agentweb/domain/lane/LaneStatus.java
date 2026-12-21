package com.example.agentweb.domain.lane;

/**
 * Lifecycle state of a task-scoped {@link LaneWorkspace}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public enum LaneStatus {

    /** Slot and tag reserved; probing ports and creating worktrees. */
    PROVISIONING,
    /** Worktrees and env files are ready for execution. */
    ACTIVE,
    /** Merging the Lane integration branch into base branches locally. */
    INTEGRATING,
    /** Removing worktrees and releasing slot and tag locks. */
    RELEASING,
    /** Terminal state after worktrees are removed and slot is freed. */
    RELEASED,
    /** Terminal state after provisioning failed and rolled back cleanly. */
    FAILED_ROLLBACK;

    /**
     * Returns {@code true} while the lane still holds or reserves a slot/tag.
     *
     * @return whether this status occupies active unique constraints
     */
    public boolean isActive() {
        return this == PROVISIONING || this == ACTIVE || this == INTEGRATING || this == RELEASING;
    }

    /**
     * Returns {@code true} when no further lifecycle transitions are permitted.
     *
     * @return whether this status is terminal
     */
    public boolean isTerminal() {
        return this == RELEASED || this == FAILED_ROLLBACK;
    }

    /**
     * Checks whether transitioning from this status to {@code target} is legal.
     *
     * @param target desired next status
     * @return {@code true} if the transition is permitted
     */
    public boolean canTransitionTo(LaneStatus target) {
        if (target == null || target == this) {
            return false;
        }
        return switch (this) {
            case PROVISIONING -> target == ACTIVE || target == FAILED_ROLLBACK;
            case ACTIVE -> target == INTEGRATING || target == RELEASING;
            case INTEGRATING -> target == ACTIVE || target == RELEASING;
            case RELEASING -> target == RELEASED;
            case RELEASED, FAILED_ROLLBACK -> false;
        };
    }
}
