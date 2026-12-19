package com.example.agentweb.app.orchestration.port;

import com.example.agentweb.domain.orchestration.DelegationMergeOutcome;
import com.example.agentweb.domain.orchestration.DelegationMergeStrategy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Integration result for a single repository within a delegation worktree.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public final class RepoIntegrationResult {

    private final String repoRelPath;
    private final DelegationMergeStrategy strategy;
    private final String beforeCommit;
    private final String afterCommit;
    private final DelegationMergeOutcome outcome;
    private final List<String> conflictFiles;
    private final String summary;

    private RepoIntegrationResult(Builder builder) {
        this.repoRelPath = requireText(builder.repoRelPath, "repoRelPath");
        this.strategy = Objects.requireNonNull(builder.strategy, "strategy must not be null");
        this.beforeCommit = requireText(builder.beforeCommit, "beforeCommit");
        this.afterCommit = builder.afterCommit;
        this.outcome = Objects.requireNonNull(builder.outcome, "outcome must not be null");
        this.conflictFiles = builder.conflictFiles == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(builder.conflictFiles));
        this.summary = builder.summary == null ? "" : builder.summary;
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
     * Returns the relative repository path.
     *
     * @return relative path ({@code "."} for single repo)
     */
    public String getRepoRelPath() {
        return repoRelPath;
    }

    /**
     * Returns the merge strategy applied or attempted.
     *
     * @return merge strategy
     */
    public DelegationMergeStrategy getStrategy() {
        return strategy;
    }

    /**
     * Returns the main branch commit OID before integration.
     *
     * @return commit OID before merge
     */
    public String getBeforeCommit() {
        return beforeCommit;
    }

    /**
     * Returns the main branch commit OID after integration, or {@code null} if not integrated.
     *
     * @return commit OID after merge, may be {@code null}
     */
    public String getAfterCommit() {
        return afterCommit;
    }

    /**
     * Returns the per-repository merge outcome.
     *
     * @return merge outcome
     */
    public DelegationMergeOutcome getOutcome() {
        return outcome;
    }

    /**
     * Returns the immutable list of conflicting file paths when {@link #getOutcome()}
     * is {@link DelegationMergeOutcome#CONFLICT}.
     *
     * @return conflicting file paths
     */
    public List<String> getConflictFiles() {
        return conflictFiles;
    }

    /**
     * Returns a human-readable diagnostic summary.
     *
     * @return summary text, never {@code null}
     */
    public String getSummary() {
        return summary;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    /**
     * Mutable builder for {@link RepoIntegrationResult}.
     *
     * @since 2026-12-19
     */
    public static final class Builder {

        private String repoRelPath;
        private DelegationMergeStrategy strategy;
        private String beforeCommit;
        private String afterCommit;
        private DelegationMergeOutcome outcome;
        private List<String> conflictFiles = Collections.emptyList();
        private String summary = "";

        private Builder() {
        }

        /**
         * Sets the relative repository path.
         *
         * @param value relative path
         * @return this builder
         */
        public Builder repoRelPath(String value) {
            this.repoRelPath = value;
            return this;
        }

        /**
         * Sets the merge strategy.
         *
         * @param value merge strategy
         * @return this builder
         */
        public Builder strategy(DelegationMergeStrategy value) {
            this.strategy = value;
            return this;
        }

        /**
         * Sets the commit OID before integration.
         *
         * @param value before commit OID
         * @return this builder
         */
        public Builder beforeCommit(String value) {
            this.beforeCommit = value;
            return this;
        }

        /**
         * Sets the commit OID after integration.
         *
         * @param value after commit OID, may be {@code null}
         * @return this builder
         */
        public Builder afterCommit(String value) {
            this.afterCommit = value;
            return this;
        }

        /**
         * Sets the per-repository merge outcome.
         *
         * @param value merge outcome
         * @return this builder
         */
        public Builder outcome(DelegationMergeOutcome value) {
            this.outcome = value;
            return this;
        }

        /**
         * Sets the conflicting file paths.
         *
         * @param value list of conflicting file paths
         * @return this builder
         */
        public Builder conflictFiles(List<String> value) {
            this.conflictFiles = value;
            return this;
        }

        /**
         * Sets the diagnostic summary.
         *
         * @param value summary text
         * @return this builder
         */
        public Builder summary(String value) {
            this.summary = value;
            return this;
        }

        /**
         * Builds an immutable {@link RepoIntegrationResult}.
         *
         * @return validated instance
         */
        public RepoIntegrationResult build() {
            return new RepoIntegrationResult(this);
        }
    }
}
