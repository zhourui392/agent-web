package com.example.agentweb.domain.orchestration;

/**
 * Lifecycle status of the physical worktree directory and private ref cleanup.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public enum DelegationCleanupStatus {
    /** No isolated worktree was allocated. */
    NONE,
    /** Worktree directory and private ref are currently present on disk. */
    ACTIVE,
    /** Worktree directory and private ref have been safely removed. */
    CLEANED,
    /** Cleanup encountered an error and may require manual inspection. */
    CLEANUP_FAILED
}
