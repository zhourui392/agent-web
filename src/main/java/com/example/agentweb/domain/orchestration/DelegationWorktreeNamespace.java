package com.example.agentweb.domain.orchestration;

import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.worktree.UserSlug;

/**
 * Private Git branch namespace and cleanup safety guard for delegation worktrees.
 *
 * <p>All isolated delegation branches use the prefix
 * {@code wt-del/<userSlug>/<runShort>/<delShort>}, strictly separated from real
 * business branches and user manual {@code wt/<userSlug>/*} worktree branches.</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
public final class DelegationWorktreeNamespace {

    /** Reserved branch prefix exclusively for automated delegation worktrees. */
    public static final String PREFIX = "wt-del/";

    private static final int MAX_PLAIN_SEGMENT_LENGTH = 16;
    private static final int SAFE_PREFIX_LENGTH = 8;
    private static final int HASH_HEX_LENGTH = 8;
    private static final String UNSAFE_SEGMENT_CHARS = "[^a-zA-Z0-9_-]";
    private static final String FALLBACK_PREFIX = "s";

    private DelegationWorktreeNamespace() {
    }

    /**
     * Converts an arbitrary identifier into a deterministic, filesystem- and ref-safe segment.
     *
     * @param rawId     raw identifier value
     * @param fieldName field name used in validation messages
     * @return safe path/ref segment
     * @throws IllegalArgumentException if {@code rawId} is {@code null} or blank
     */
    public static String shortSegment(String rawId, String fieldName) {
        if (rawId == null || rawId.trim().isEmpty()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        String trimmed = rawId.trim();
        String sanitized = trimmed.replaceAll(UNSAFE_SEGMENT_CHARS, "-");
        if (sanitized.equals(trimmed)
                && trimmed.length() <= MAX_PLAIN_SEGMENT_LENGTH
                && Character.isLetterOrDigit(trimmed.charAt(0))) {
            return trimmed;
        }
        String prefix = safePrefix(sanitized);
        String digest = CanonicalHashing.sha256(trimmed).substring(0, HASH_HEX_LENGTH);
        return prefix + "-" + digest;
    }

    /**
     * Builds the private branch ref for a delegation worktree.
     *
     * @param userId       owning user identifier, may be {@code null} or blank for local mode
     * @param runId        parent run identifier
     * @param delegationId delegation identifier
     * @return private ref of the form {@code wt-del/<userSlug>/<runShort>/<delShort>}
     */
    public static String buildPrivateRef(String userId, String runId, String delegationId) {
        return PREFIX
                + UserSlug.slug(userId)
                + "/"
                + shortSegment(runId, "runId")
                + "/"
                + shortSegment(delegationId, "delegationId");
    }

    /**
     * Checks whether a branch ref carries the delegation worktree prefix.
     *
     * @param ref branch reference name, may be {@code null}
     * @return {@code true} if {@code ref} starts with {@link #PREFIX}
     */
    public static boolean isDelegationRef(String ref) {
        return ref != null && ref.startsWith(PREFIX);
    }

    /**
     * Asserts that a branch ref belongs strictly to the specified user's delegation
     * namespace and contains no unsafe ref syntax before deletion.
     *
     * @param ref    branch reference to validate
     * @param userId owning user identifier, may be {@code null} or blank for local mode
     * @return the validated branch ref
     * @throws IllegalStateException if the ref is outside the user's removable namespace
     */
    public static String requireRemovableRef(String ref, String userId) {
        String expectedPrefix = PREFIX + UserSlug.slug(userId) + "/";
        if (ref == null || !ref.startsWith(expectedPrefix) || ref.length() == expectedPrefix.length()) {
            throw new IllegalStateException("Ref is outside removable delegation namespace: " + ref);
        }
        if (hasUnsafeRefPattern(ref)) {
            throw new IllegalStateException("Ref is outside removable delegation namespace: " + ref);
        }
        return ref;
    }

    private static boolean hasUnsafeRefPattern(String ref) {
        if (ref.contains("..") || ref.contains("//") || ref.contains("\\")) {
            return true;
        }
        if (ref.endsWith("/") || ref.endsWith(".lock")) {
            return true;
        }
        for (int i = 0; i < ref.length(); i++) {
            if (Character.isWhitespace(ref.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static String safePrefix(String sanitized) {
        String stripped = sanitized;
        int start = 0;
        while (start < stripped.length() && stripped.charAt(start) == '-') {
            start++;
        }
        stripped = stripped.substring(start);
        if (stripped.isEmpty()) {
            return FALLBACK_PREFIX;
        }
        if (!Character.isLetterOrDigit(stripped.charAt(0))) {
            stripped = FALLBACK_PREFIX + stripped;
        }
        int end = Math.min(stripped.length(), SAFE_PREFIX_LENGTH);
        while (end > 1 && stripped.charAt(end - 1) == '-') {
            end--;
        }
        return stripped.substring(0, end);
    }
}
