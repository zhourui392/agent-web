package com.example.agentweb.domain.orchestration;

import java.util.Locale;

/**
 * Strategy used when integrating a delegation branch into the main workspace branch.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public enum DelegationMergeStrategy {
    /** Creates a non-fast-forward merge commit preserving branch history. */
    MERGE_NO_FF,
    /** Squashes all delegation commits into a single commit on the main branch. */
    SQUASH_COMMIT;

    /**
     * Parses a strategy string or returns {@link #MERGE_NO_FF} when blank.
     *
     * @param raw raw strategy name, may be {@code null} or blank
     * @return resolved merge strategy
     * @throws IllegalArgumentException if {@code raw} does not match a known strategy
     */
    public static DelegationMergeStrategy parseOrDefault(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return MERGE_NO_FF;
        }
        return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}
