package com.example.agentweb.domain.orchestration;

import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;

/**
 * Workspace execution mode assigned to an orchestrated role delegation.
 *
 * <p>Under master orchestration, any role permitted to write code is always
 * isolated inside its own Git worktree rather than mutating the main workspace.</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
public enum DelegationWorkspaceMode {
    /** Executes in the main workspace with read-only sandbox constraints. */
    READ_ONLY,
    /** Executes inside an isolated private Git worktree with workspace-write access. */
    ISOLATED_WRITE;

    /**
     * Maps a role's configured {@link SubAgentWorkspaceAccess} to its orchestration workspace mode.
     *
     * @param access role workspace access level, may be {@code null}
     * @return {@link #READ_ONLY} for read-only roles, {@link #ISOLATED_WRITE} otherwise
     */
    public static DelegationWorkspaceMode fromWorkspaceAccess(SubAgentWorkspaceAccess access) {
        return access == SubAgentWorkspaceAccess.READ_ONLY ? READ_ONLY : ISOLATED_WRITE;
    }
}
