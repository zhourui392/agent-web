package com.example.agentweb.app.orchestration.port;

import com.example.agentweb.domain.orchestration.DelegationWorktree;

import java.util.Objects;

/**
 * Request to auto-snapshot uncommitted changes inside a delegation worktree and
 * recompute its diff statistics against each baseline commit.
 *
 * @param userId        owning user identifier used for identity-only commit metadata, may be {@code null}
 * @param worktree      delegation worktree to snapshot
 * @param commitMessage optional commit message used when uncommitted changes exist
 * @author zhourui
 * @since 2026-12-19
 */
public record SnapshotWorktreeRequest(
        String userId,
        DelegationWorktree worktree,
        String commitMessage) {

    /**
     * Validates non-null invariants.
     *
     * @param userId        owning user identifier
     * @param worktree      delegation worktree to snapshot
     * @param commitMessage optional commit message
     */
    public SnapshotWorktreeRequest {
        Objects.requireNonNull(worktree, "worktree must not be null");
    }
}
