package com.example.agentweb.domain.orchestration;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable value object encapsulating the isolated worktree layout and lifecycle
 * state for one write delegation (single-repository or nested multi-repository).
 *
 * @author zhourui
 * @since 2026-12-19
 */
@JsonDeserialize(builder = DelegationWorktree.Builder.class)
public final class DelegationWorktree {

    private final String worktreeRoot;
    private final List<DelegationRepoWorktree> repos;
    private final DelegationIntegrationStatus integrationStatus;
    private final DelegationCleanupStatus cleanupStatus;

    private DelegationWorktree(Builder builder) {
        this.worktreeRoot = requireText(builder.worktreeRoot, "worktreeRoot");
        this.repos = validateRepos(builder.repos);
        this.integrationStatus = builder.integrationStatus == null
                ? DelegationIntegrationStatus.UNMERGED
                : builder.integrationStatus;
        this.cleanupStatus = builder.cleanupStatus == null
                ? DelegationCleanupStatus.ACTIVE
                : builder.cleanupStatus;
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
                .worktreeRoot(worktreeRoot)
                .repos(repos)
                .integrationStatus(integrationStatus)
                .cleanupStatus(cleanupStatus);
    }

    /**
     * Returns the root directory path of the isolated worktree.
     *
     * @return worktree root path
     */
    public String getWorktreeRoot() {
        return worktreeRoot;
    }

    /**
     * Returns the primary working directory path for launching a role agent.
     *
     * @return primary worktree path
     */
    public String primaryWorktreePath() {
        return worktreeRoot;
    }

    /**
     * Returns the immutable list of repository worktree entries.
     *
     * @return repository entries
     */
    public List<DelegationRepoWorktree> getRepos() {
        return repos;
    }

    /**
     * Returns the integration status of this worktree.
     *
     * @return integration status
     */
    public DelegationIntegrationStatus getIntegrationStatus() {
        return integrationStatus;
    }

    /**
     * Returns the cleanup status of this worktree.
     *
     * @return cleanup status
     */
    public DelegationCleanupStatus getCleanupStatus() {
        return cleanupStatus;
    }

    /**
     * Finds a repository worktree entry by relative path.
     *
     * @param repoRelPath POSIX relative repository path
     * @return matching entry if present
     */
    public Optional<DelegationRepoWorktree> findRepo(String repoRelPath) {
        if (repoRelPath == null) {
            return Optional.empty();
        }
        for (DelegationRepoWorktree entry : repos) {
            if (entry.getRepoRelPath().equals(repoRelPath)) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    /**
     * Sums changed file counts across all repository entries.
     *
     * @return total changed files
     */
    public int totalChangedFiles() {
        int total = 0;
        for (DelegationRepoWorktree entry : repos) {
            total += entry.getChangedFilesCount();
        }
        return total;
    }

    /**
     * Sums inserted line counts across all repository entries.
     *
     * @return total insertions
     */
    public int totalInsertions() {
        int total = 0;
        for (DelegationRepoWorktree entry : repos) {
            total += entry.getInsertions();
        }
        return total;
    }

    /**
     * Sums deleted line counts across all repository entries.
     *
     * @return total deletions
     */
    public int totalDeletions() {
        int total = 0;
        for (DelegationRepoWorktree entry : repos) {
            total += entry.getDeletions();
        }
        return total;
    }

    /**
     * Returns whether any repository entry has changes ahead of its baseline commit.
     *
     * @return {@code true} if at least one repo changed
     */
    public boolean hasAnyChanges() {
        for (DelegationRepoWorktree entry : repos) {
            if (entry.isHasChanges()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Validates that every repository entry's private ref is strictly removable by the user.
     *
     * @param userId owning user identifier, may be {@code null} for local mode
     * @throws IllegalStateException if any entry's ref falls outside the user's namespace
     */
    public void validateAllRemovable(String userId) {
        for (DelegationRepoWorktree entry : repos) {
            entry.requireRemovablePrivateRef(userId);
        }
    }

    /**
     * Returns a copy with updated repository entries.
     *
     * @param updatedRepos new repository entries
     * @return updated worktree value object
     */
    public DelegationWorktree withRepos(List<DelegationRepoWorktree> updatedRepos) {
        return toBuilder().repos(updatedRepos).build();
    }

    /**
     * Returns a copy with updated integration status.
     *
     * @param status new integration status
     * @return updated worktree value object
     */
    public DelegationWorktree withIntegrationStatus(DelegationIntegrationStatus status) {
        return toBuilder().integrationStatus(status).build();
    }

    /**
     * Returns a copy with updated cleanup status.
     *
     * @param status new cleanup status
     * @return updated worktree value object
     */
    public DelegationWorktree withCleanupStatus(DelegationCleanupStatus status) {
        return toBuilder().cleanupStatus(status).build();
    }

    private static List<DelegationRepoWorktree> validateRepos(List<DelegationRepoWorktree> raw) {
        if (raw == null || raw.isEmpty()) {
            throw new IllegalArgumentException("repos must not be empty");
        }
        List<DelegationRepoWorktree> copy = new ArrayList<>(raw.size());
        Set<String> seen = new HashSet<>();
        for (DelegationRepoWorktree entry : raw) {
            if (entry == null) {
                throw new IllegalArgumentException("repos must not contain null entries");
            }
            if (!seen.add(entry.getRepoRelPath())) {
                throw new IllegalArgumentException("Duplicate repoRelPath: " + entry.getRepoRelPath());
            }
            copy.add(entry);
        }
        return Collections.unmodifiableList(copy);
    }

    private static String requireText(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof DelegationWorktree that)) {
            return false;
        }
        return Objects.equals(worktreeRoot, that.worktreeRoot)
                && Objects.equals(repos, that.repos)
                && integrationStatus == that.integrationStatus
                && cleanupStatus == that.cleanupStatus;
    }

    @Override
    public int hashCode() {
        return Objects.hash(worktreeRoot, repos, integrationStatus, cleanupStatus);
    }

    @Override
    public String toString() {
        return "DelegationWorktree{worktreeRoot='" + worktreeRoot
                + "', repos=" + repos.size()
                + ", integrationStatus=" + integrationStatus
                + ", cleanupStatus=" + cleanupStatus + '}';
    }

    /**
     * Mutable builder for {@link DelegationWorktree}.
     *
     * @since 2026-12-19
     */
    @JsonPOJOBuilder(withPrefix = "")
    public static final class Builder {

        private String worktreeRoot;
        private List<DelegationRepoWorktree> repos = Collections.emptyList();
        private DelegationIntegrationStatus integrationStatus = DelegationIntegrationStatus.UNMERGED;
        private DelegationCleanupStatus cleanupStatus = DelegationCleanupStatus.ACTIVE;

        private Builder() {
        }

        /**
         * Sets the worktree root path.
         *
         * @param value normalized absolute path
         * @return this builder
         */
        public Builder worktreeRoot(String value) {
            this.worktreeRoot = value;
            return this;
        }

        /**
         * Sets the repository worktree entries.
         *
         * @param value non-empty list of entries
         * @return this builder
         */
        public Builder repos(List<DelegationRepoWorktree> value) {
            this.repos = value;
            return this;
        }

        /**
         * Sets the integration status.
         *
         * @param value integration status
         * @return this builder
         */
        public Builder integrationStatus(DelegationIntegrationStatus value) {
            this.integrationStatus = value;
            return this;
        }

        /**
         * Sets the cleanup status.
         *
         * @param value cleanup status
         * @return this builder
         */
        public Builder cleanupStatus(DelegationCleanupStatus value) {
            this.cleanupStatus = value;
            return this;
        }

        /**
         * Builds an immutable {@link DelegationWorktree}.
         *
         * @return validated instance
         */
        public DelegationWorktree build() {
            return new DelegationWorktree(this);
        }
    }
}
