package com.example.agentweb.domain.orchestration;

/**
 * Status of integrating a delegation worktree back into the main workspace branch.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public enum DelegationIntegrationStatus {
    /** No write worktree or no integration applicable (e.g. read-only delegation). */
    NONE,
    /** Worktree has been allocated or snapshotted but not yet integrated. */
    UNMERGED,
    /** Changes were cleanly integrated into the main working branch. */
    INTEGRATED,
    /** Conflict preflight detected conflicts; main workspace was left untouched. */
    CONFLICT,
    /** Worktree changes were intentionally discarded without integrating. */
    DISCARDED
}
