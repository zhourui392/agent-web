package com.example.agentweb.domain.orchestration;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable value object describing one isolated repository worktree inside a delegation.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@JsonDeserialize(builder = DelegationRepoWorktree.Builder.class)
public final class DelegationRepoWorktree {

    private final String repoRelPath;
    private final String baseCommit;
    private final String worktreePath;
    private final String privateRef;
    private final String headCommit;
    private final int changedFilesCount;
    private final int insertions;
    private final int deletions;
    private final String diffStat;
    private final boolean hasChanges;
    private final boolean dirtyBaselineApplied;
    private final List<String> changedFiles;

    private DelegationRepoWorktree(Builder builder) {
        this.repoRelPath = validateRepoRelPath(builder.repoRelPath);
        this.baseCommit = requireText(builder.baseCommit, "baseCommit");
        this.worktreePath = requireText(builder.worktreePath, "worktreePath");
        this.privateRef = validatePrivateRef(builder.privateRef);
        this.headCommit = isBlank(builder.headCommit) ? this.baseCommit : builder.headCommit.trim();
        this.changedFilesCount = requireNonNegative(builder.changedFilesCount, "changedFilesCount");
        this.insertions = requireNonNegative(builder.insertions, "insertions");
        this.deletions = requireNonNegative(builder.deletions, "deletions");
        this.diffStat = builder.diffStat == null ? "" : builder.diffStat;
        this.hasChanges = builder.hasChanges;
        this.dirtyBaselineApplied = builder.dirtyBaselineApplied;
        this.changedFiles = builder.changedFiles == null || builder.changedFiles.isEmpty()
                ? Collections.emptyList()
                : Collections.unmodifiableList(builder.changedFiles);
    }

    /**
     * Creates a new builder.
     *
     * @return new builder instance
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Creates a builder initialized with this object's values.
     *
     * @return copy builder
     */
    public Builder toBuilder() {
        return builder()
                .repoRelPath(repoRelPath)
                .baseCommit(baseCommit)
                .worktreePath(worktreePath)
                .privateRef(privateRef)
                .headCommit(headCommit)
                .changedFilesCount(changedFilesCount)
                .insertions(insertions)
                .deletions(deletions)
                .diffStat(diffStat)
                .hasChanges(hasChanges)
                .dirtyBaselineApplied(dirtyBaselineApplied)
                .changedFiles(changedFiles);
    }

    /**
     * Validates and returns this entry's private ref for deletion by the given user.
     *
     * @param userId owning user identifier, may be {@code null} for local mode
     * @return validated private ref
     */
    public String requireRemovablePrivateRef(String userId) {
        return DelegationWorktreeNamespace.requireRemovableRef(privateRef, userId);
    }

    /**
     * Returns the POSIX relative path of the repository within the workspace.
     *
     * @return relative repository path ({@code "."} for a single-repo workspace)
     */
    public String getRepoRelPath() {
        return repoRelPath;
    }

    /**
     * Returns the baseline commit OID from which the worktree was created.
     *
     * @return baseline commit OID
     */
    public String getBaseCommit() {
        return baseCommit;
    }

    /**
     * Returns the normalized absolute real path of the isolated worktree directory.
     *
     * @return worktree directory path
     */
    public String getWorktreePath() {
        return worktreePath;
    }

    /**
     * Returns the private delegation branch reference.
     *
     * @return private ref under {@link DelegationWorktreeNamespace#PREFIX}
     */
    public String getPrivateRef() {
        return privateRef;
    }

    /**
     * Returns the latest commit OID observed on the private branch.
     *
     * @return head commit OID
     */
    public String getHeadCommit() {
        return headCommit;
    }

    /**
     * Returns the number of files changed relative to {@link #getBaseCommit()}.
     *
     * @return changed file count
     */
    public int getChangedFilesCount() {
        return changedFilesCount;
    }

    /**
     * Returns the number of inserted lines relative to {@link #getBaseCommit()}.
     *
     * @return inserted line count
     */
    public int getInsertions() {
        return insertions;
    }

    /**
     * Returns the number of deleted lines relative to {@link #getBaseCommit()}.
     *
     * @return deleted line count
     */
    public int getDeletions() {
        return deletions;
    }

    /**
     * Returns the truncated {@code git diff --stat} summary.
     *
     * @return diff stat text, never {@code null}
     */
    public String getDiffStat() {
        return diffStat;
    }

    /**
     * Indicates whether the private branch has commits ahead of {@link #getBaseCommit()}.
     *
     * @return {@code true} if changes exist
     */
    public boolean isHasChanges() {
        return hasChanges;
    }

    /**
     * Indicates whether an anonymous dirty-workspace snapshot commit was used as the baseline.
     *
     * @return {@code true} if a dirty baseline snapshot was applied
     */
    public boolean isDirtyBaselineApplied() {
        return dirtyBaselineApplied;
    }

    /**
     * Returns the relative file paths changed between {@link #getBaseCommit()} and {@link #getHeadCommit()}.
     *
     * @return changed file list (empty for legacy records or no-change snapshots)
     */
    public List<String> getChangedFiles() {
        return changedFiles;
    }

    private static String validateRepoRelPath(String raw) {
        String value = requireText(raw, "repoRelPath");
        if (".".equals(value)) {
            return value;
        }
        if (value.startsWith("/") || value.contains("\\")) {
            throw new IllegalArgumentException("Invalid repoRelPath: " + raw);
        }
        String[] segments = value.split("/");
        for (String segment : segments) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException("Invalid repoRelPath segment: " + raw);
            }
        }
        return value;
    }

    private static String validatePrivateRef(String raw) {
        String value = requireText(raw, "privateRef");
        if (!DelegationWorktreeNamespace.isDelegationRef(value)) {
            throw new IllegalArgumentException("privateRef must start with "
                    + DelegationWorktreeNamespace.PREFIX + ": " + raw);
        }
        return value;
    }

    private static int requireNonNegative(int value, String field) {
        if (value < 0) {
            throw new IllegalArgumentException(field + " must be >= 0");
        }
        return value;
    }

    private static String requireText(String value, String field) {
        if (isBlank(value)) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof DelegationRepoWorktree that)) {
            return false;
        }
        return hasMatchingMetrics(that) && hasMatchingFields(that);
    }

    private boolean hasMatchingMetrics(DelegationRepoWorktree that) {
        return changedFilesCount == that.changedFilesCount
                && insertions == that.insertions
                && deletions == that.deletions
                && hasChanges == that.hasChanges
                && dirtyBaselineApplied == that.dirtyBaselineApplied;
    }

    private boolean hasMatchingFields(DelegationRepoWorktree that) {
        return Objects.equals(repoRelPath, that.repoRelPath)
                && Objects.equals(baseCommit, that.baseCommit)
                && Objects.equals(worktreePath, that.worktreePath)
                && Objects.equals(privateRef, that.privateRef)
                && Objects.equals(headCommit, that.headCommit)
                && Objects.equals(diffStat, that.diffStat);
    }

    @Override
    public int hashCode() {
        return Objects.hash(repoRelPath, baseCommit, worktreePath, privateRef, headCommit,
                changedFilesCount, insertions, deletions, diffStat, hasChanges,
                dirtyBaselineApplied);
    }

    @Override
    public String toString() {
        return "DelegationRepoWorktree{repoRelPath='" + repoRelPath
                + "', privateRef='" + privateRef
                + "', headCommit='" + headCommit
                + "', hasChanges=" + hasChanges + '}';
    }

    /**
     * Mutable builder for {@link DelegationRepoWorktree}.
     *
     * @since 2026-12-19
     */
    @JsonPOJOBuilder(withPrefix = "")
    public static final class Builder {

        private String repoRelPath;
        private String baseCommit;
        private String worktreePath;
        private String privateRef;
        private String headCommit;
        private int changedFilesCount;
        private int insertions;
        private int deletions;
        private String diffStat = "";
        private boolean hasChanges;
        private boolean dirtyBaselineApplied;
        private List<String> changedFiles = Collections.emptyList();

        private Builder() {
        }

        /**
         * Sets the relative repository path.
         *
         * @param value relative path ({@code "."} for single repo)
         * @return this builder
         */
        public Builder repoRelPath(String value) {
            this.repoRelPath = value;
            return this;
        }

        /**
         * Sets the baseline commit OID.
         *
         * @param value baseline commit OID
         * @return this builder
         */
        public Builder baseCommit(String value) {
            this.baseCommit = value;
            return this;
        }

        /**
         * Sets the isolated worktree directory path.
         *
         * @param value real absolute directory path
         * @return this builder
         */
        public Builder worktreePath(String value) {
            this.worktreePath = value;
            return this;
        }

        /**
         * Sets the private delegation branch ref.
         *
         * @param value private ref starting with {@link DelegationWorktreeNamespace#PREFIX}
         * @return this builder
         */
        public Builder privateRef(String value) {
            this.privateRef = value;
            return this;
        }

        /**
         * Sets the head commit OID on the private branch.
         *
         * @param value head commit OID
         * @return this builder
         */
        public Builder headCommit(String value) {
            this.headCommit = value;
            return this;
        }

        /**
         * Sets the changed file count.
         *
         * @param value count >= 0
         * @return this builder
         */
        public Builder changedFilesCount(int value) {
            this.changedFilesCount = value;
            return this;
        }

        /**
         * Sets the inserted line count.
         *
         * @param value count >= 0
         * @return this builder
         */
        public Builder insertions(int value) {
            this.insertions = value;
            return this;
        }

        /**
         * Sets the deleted line count.
         *
         * @param value count >= 0
         * @return this builder
         */
        public Builder deletions(int value) {
            this.deletions = value;
            return this;
        }

        /**
         * Sets the diff stat summary.
         *
         * @param value summary text
         * @return this builder
         */
        public Builder diffStat(String value) {
            this.diffStat = value;
            return this;
        }

        /**
         * Sets whether changes exist relative to the baseline commit.
         *
         * @param value change flag
         * @return this builder
         */
        public Builder hasChanges(boolean value) {
            this.hasChanges = value;
            return this;
        }

        /**
         * Sets whether a dirty baseline snapshot was applied.
         *
         * @param value baseline flag
         * @return this builder
         */
        public Builder dirtyBaselineApplied(boolean value) {
            this.dirtyBaselineApplied = value;
            return this;
        }

        /**
         * Sets changed file paths captured from {@code git diff --numstat}.
         *
         * @param value relative changed file paths
         * @return this builder
         */
        public Builder changedFiles(List<String> value) {
            this.changedFiles = value;
            return this;
        }

        /**
         * Builds an immutable {@link DelegationRepoWorktree}.
         *
         * @return validated instance
         */
        public DelegationRepoWorktree build() {
            return new DelegationRepoWorktree(this);
        }
    }
}
