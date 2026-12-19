package com.example.agentweb.domain.orchestration;

/**
 * Outcome recorded per repository in the delegation merge audit log.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public enum DelegationMergeOutcome {
    /** Changes were cleanly integrated (or already an ancestor / no-op). */
    INTEGRATED,
    /** Conflict preflight found conflicting files; main repository was not modified. */
    CONFLICT,
    /** Integration was rejected before merging (e.g. main repository is dirty). */
    REJECTED,
    /** Integration failed unexpectedly during merge or commit execution. */
    FAILED
}
