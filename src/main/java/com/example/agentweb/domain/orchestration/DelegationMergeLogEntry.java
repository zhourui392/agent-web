package com.example.agentweb.domain.orchestration;

import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable audit log record for a single repository integration attempt.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Getter
public final class DelegationMergeLogEntry {

    private final String id;
    private final String delegationId;
    private final String repoRelPath;
    private final DelegationMergeStrategy strategy;
    private final String beforeCommit;
    private final String afterCommit;
    private final DelegationMergeOutcome outcome;
    private final String conflictFilesJson;
    private final Instant createdAt;

    private DelegationMergeLogEntry(Builder builder) {
        this.id = requireText(builder.id, "id");
        this.delegationId = requireText(builder.delegationId, "delegationId");
        this.repoRelPath = requireText(builder.repoRelPath, "repoRelPath");
        this.strategy = Objects.requireNonNull(builder.strategy, "strategy must not be null");
        this.beforeCommit = requireText(builder.beforeCommit, "beforeCommit");
        this.afterCommit = builder.afterCommit;
        this.outcome = Objects.requireNonNull(builder.outcome, "outcome must not be null");
        this.conflictFilesJson = builder.conflictFilesJson;
        this.createdAt = Objects.requireNonNull(builder.createdAt, "createdAt must not be null");
    }

    /**
     * Creates a new builder.
     *
     * @return new builder instance
     */
    public static Builder builder() {
        return new Builder();
    }

    private static String requireText(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    /**
     * Mutable builder for {@link DelegationMergeLogEntry}.
     *
     * @since 2026-12-19
     */
    public static final class Builder {

        private String id;
        private String delegationId;
        private String repoRelPath;
        private DelegationMergeStrategy strategy;
        private String beforeCommit;
        private String afterCommit;
        private DelegationMergeOutcome outcome;
        private String conflictFilesJson;
        private Instant createdAt;

        private Builder() {
        }

        /**
         * Sets the audit entry ID.
         *
         * @param value audit entry ID
         * @return this builder
         */
        public Builder id(String value) {
            this.id = value;
            return this;
        }

        /**
         * Sets the delegation ID.
         *
         * @param value delegation ID
         * @return this builder
         */
        public Builder delegationId(String value) {
            this.delegationId = value;
            return this;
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
         * Sets the commit before merge.
         *
         * @param value commit OID before merge
         * @return this builder
         */
        public Builder beforeCommit(String value) {
            this.beforeCommit = value;
            return this;
        }

        /**
         * Sets the commit after merge.
         *
         * @param value commit OID after merge, may be {@code null}
         * @return this builder
         */
        public Builder afterCommit(String value) {
            this.afterCommit = value;
            return this;
        }

        /**
         * Sets the merge outcome.
         *
         * @param value merge outcome
         * @return this builder
         */
        public Builder outcome(DelegationMergeOutcome value) {
            this.outcome = value;
            return this;
        }

        /**
         * Sets serialized conflicting file paths.
         *
         * @param value conflict files JSON, may be {@code null}
         * @return this builder
         */
        public Builder conflictFilesJson(String value) {
            this.conflictFilesJson = value;
            return this;
        }

        /**
         * Sets creation timestamp.
         *
         * @param value creation instant
         * @return this builder
         */
        public Builder createdAt(Instant value) {
            this.createdAt = value;
            return this;
        }

        /**
         * Builds an immutable {@link DelegationMergeLogEntry}.
         *
         * @return validated entry
         */
        public DelegationMergeLogEntry build() {
            return new DelegationMergeLogEntry(this);
        }
    }
}
