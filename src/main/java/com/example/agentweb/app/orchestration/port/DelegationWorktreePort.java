package com.example.agentweb.app.orchestration.port;

import com.example.agentweb.domain.orchestration.DelegationWorktree;

/**
 * Port encapsulating isolated Git worktree lifecycle, auto-snapshotting, diff
 * inspection, serial conflict-checked local integration, and safe cleanup.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public interface DelegationWorktreePort {

    /**
     * Allocates isolated worktree(s) on private {@code wt-del/} branches.
     *
     * @param request allocation request
     * @return allocated worktree metadata
     */
    DelegationWorktree allocate(AllocateWorktreeRequest request);

    /**
     * Auto-commits uncommitted changes using commit identity only (never push credentials)
     * and computes updated diff statistics.
     *
     * @param request snapshot request
     * @return updated worktree metadata
     */
    DelegationWorktree snapshot(SnapshotWorktreeRequest request);

    /**
     * Reads unified diff details for a single repository in a delegation worktree.
     *
     * @param request diff inspection request
     * @return diff detail payload
     */
    DelegationDiffDetail diffDetail(DiffDetailRequest request);

    /**
     * Preflights and serially integrates delegation commits into the main working branch
     * without running {@code git push}.
     *
     * @param request integration request
     * @return integration outcome and per-repo audit results
     */
    IntegrationOutcome integrate(IntegrateWorktreeRequest request);

    /**
     * Safely removes the isolated worktree directories and verified {@code wt-del/} refs.
     *
     * @param request cleanup request
     * @return cleanup outcome
     */
    CleanupOutcome cleanup(CleanupWorktreeRequest request);
}
