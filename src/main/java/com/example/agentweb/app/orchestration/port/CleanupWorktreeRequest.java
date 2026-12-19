package com.example.agentweb.app.orchestration.port;

import com.example.agentweb.domain.orchestration.DelegationWorktree;

import java.util.Objects;

/**
 * Request to safely remove a delegation worktree directory and its {@code wt-del/} private refs.
 *
 * @param userId     owning user identifier used to enforce namespace removal invariants
 * @param workingDir main workspace root directory path
 * @param worktree   delegation worktree to clean up
 * @author zhourui
 * @since 2026-12-19
 */
public record CleanupWorktreeRequest(
        String userId,
        String workingDir,
        DelegationWorktree worktree) {

    /**
     * Validates required fields.
     *
     * @param userId     owning user identifier
     * @param workingDir main workspace directory path
     * @param worktree   delegation worktree
     */
    public CleanupWorktreeRequest {
        if (workingDir == null || workingDir.trim().isEmpty()) {
            throw new IllegalArgumentException("workingDir must not be blank");
        }
        workingDir = workingDir.trim();
        Objects.requireNonNull(worktree, "worktree must not be null");
    }
}
