package com.example.agentweb.app.orchestration.port;

import com.example.agentweb.domain.orchestration.DelegationWorktree;

import java.util.Objects;

/**
 * Request to inspect unified diff details for a delegation worktree repository.
 *
 * @param worktree    delegation worktree to inspect
 * @param repoRelPath optional relative repository path (defaults to sole repo if blank)
 * @param filePath    optional relative file path filter within the repository
 * @param maxBytes    optional maximum diff output bytes (bounded by adapter limits)
 * @author zhourui
 * @since 2026-12-19
 */
public record DiffDetailRequest(
        DelegationWorktree worktree,
        String repoRelPath,
        String filePath,
        int maxBytes) {

    /**
     * Validates non-null invariants.
     *
     * @param worktree    delegation worktree to inspect
     * @param repoRelPath optional relative repository path
     * @param filePath    optional relative file path filter
     * @param maxBytes    requested maximum diff output bytes
     */
    public DiffDetailRequest {
        Objects.requireNonNull(worktree, "worktree must not be null");
    }
}
