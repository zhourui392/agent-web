package com.example.agentweb.app.orchestration.port;

import com.example.agentweb.domain.orchestration.DelegationMergeStrategy;
import com.example.agentweb.domain.orchestration.DelegationWorktree;

import java.util.Objects;

/**
 * Request to serially preflight and integrate a delegation worktree back into the
 * main workspace working branch without pushing to any remote.
 *
 * @param userId     owning user identifier used for identity-only merge commits, may be {@code null}
 * @param workingDir main workspace root directory path
 * @param worktree   delegation worktree to integrate
 * @param strategy   merge strategy (defaults to {@link DelegationMergeStrategy#MERGE_NO_FF})
 * @author zhourui
 * @since 2026-12-19
 */
public record IntegrateWorktreeRequest(
        String userId,
        String workingDir,
        DelegationWorktree worktree,
        DelegationMergeStrategy strategy) {

    /**
     * Validates required fields and applies the default merge strategy.
     *
     * @param userId     owning user identifier
     * @param workingDir main workspace directory path
     * @param worktree   delegation worktree
     * @param strategy   merge strategy, nullable
     */
    public IntegrateWorktreeRequest {
        if (workingDir == null || workingDir.trim().isEmpty()) {
            throw new IllegalArgumentException("workingDir must not be blank");
        }
        workingDir = workingDir.trim();
        Objects.requireNonNull(worktree, "worktree must not be null");
        strategy = strategy == null ? DelegationMergeStrategy.MERGE_NO_FF : strategy;
    }
}
