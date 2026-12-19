package com.example.agentweb.app.orchestration.port;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Unified diff inspection result for one repository inside a delegation worktree.
 *
 * @param repoRelPath  relative repository path within the workspace
 * @param diffText     unified diff text (possibly truncated)
 * @param truncated    {@code true} if {@code diffText} was truncated at {@code maxBytes}
 * @param changedFiles immutable list of changed file paths relative to the repository
 * @author zhourui
 * @since 2026-12-19
 */
public record DelegationDiffDetail(
        String repoRelPath,
        String diffText,
        boolean truncated,
        List<String> changedFiles) {

    /**
     * Defensively copies {@code changedFiles} into an immutable list.
     *
     * @param repoRelPath  relative repository path
     * @param diffText     unified diff text
     * @param truncated    truncation flag
     * @param changedFiles changed file paths
     */
    public DelegationDiffDetail {
        diffText = diffText == null ? "" : diffText;
        changedFiles = changedFiles == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(changedFiles));
    }
}
