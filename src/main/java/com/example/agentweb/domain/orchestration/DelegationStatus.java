package com.example.agentweb.domain.orchestration;

/**
 * Lifecycle status of a dynamically spawned role agent delegation.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public enum DelegationStatus {
    /** Persisted and waiting for worktree allocation and runtime launch. */
    PENDING,
    /** Role agent subprocess is actively executing. */
    RUNNING,
    /** Process exited cleanly and uncommitted changes are being auto-snapshotted. */
    SNAPSHOTTING,
    /** Cancellation has been requested and stop signal dispatch is in progress. */
    CANCEL_REQUESTED,
    /** Execution (and optional snapshotting) completed successfully. */
    SUCCEEDED,
    /** Launch, runtime execution, or snapshotting failed. */
    FAILED,
    /** Terminated due to user or parent-run cancellation. */
    CANCELLED,
    /** Interrupted by service restart while non-terminal. */
    INTERRUPTED;

    /**
     * Returns whether this status is terminal.
     *
     * @return {@code true} if no further lifecycle transitions are allowed
     */
    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED || this == INTERRUPTED;
    }

    /**
     * Returns whether this status is still active (non-terminal).
     *
     * @return {@code true} if the delegation has not reached a terminal state
     */
    public boolean isActive() {
        return !isTerminal();
    }
}
