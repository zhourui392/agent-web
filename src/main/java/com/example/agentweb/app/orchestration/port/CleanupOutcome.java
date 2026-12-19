package com.example.agentweb.app.orchestration.port;

import com.example.agentweb.domain.orchestration.DelegationCleanupStatus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Result of cleaning up a delegation worktree and its private refs.
 *
 * @param cleanupStatus resulting cleanup status
 * @param removedRefs   immutable list of private refs removed during cleanup
 * @param message       human-readable summary
 * @author zhourui
 * @since 2026-12-19
 */
public record CleanupOutcome(
        DelegationCleanupStatus cleanupStatus,
        List<String> removedRefs,
        String message) {

    /**
     * Validates non-null status and defensively copies {@code removedRefs}.
     *
     * @param cleanupStatus resulting cleanup status
     * @param removedRefs   removed private refs
     * @param message       human-readable summary
     */
    public CleanupOutcome {
        Objects.requireNonNull(cleanupStatus, "cleanupStatus must not be null");
        removedRefs = removedRefs == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(removedRefs));
        message = message == null ? "" : message;
    }
}
