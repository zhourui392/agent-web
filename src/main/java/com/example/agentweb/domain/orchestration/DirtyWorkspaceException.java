package com.example.agentweb.domain.orchestration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Exception thrown when allocating a write worktree against a dirty main workspace
 * without explicitly opting in to an anonymous tracked-change baseline snapshot.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public class DirtyWorkspaceException extends RuntimeException {

    private final List<String> dirtyRepos;
    private final String details;

    /**
     * Constructs a dirty workspace exception.
     *
     * @param message    human-readable failure summary
     * @param dirtyRepos relative paths of repositories containing uncommitted changes
     * @param details    truncated git status summary for diagnostics
     */
    public DirtyWorkspaceException(String message, List<String> dirtyRepos, String details) {
        super(message);
        if (dirtyRepos == null) {
            this.dirtyRepos = Collections.emptyList();
        } else {
            this.dirtyRepos = Collections.unmodifiableList(new ArrayList<>(dirtyRepos));
        }
        this.details = details == null ? "" : details;
    }

    /**
     * Returns the immutable list of dirty repository relative paths.
     *
     * @return dirty repository relative paths
     */
    public List<String> getDirtyRepos() {
        return dirtyRepos;
    }

    /**
     * Returns the diagnostic git status summary.
     *
     * @return status details, never {@code null}
     */
    public String getDetails() {
        return details;
    }
}
