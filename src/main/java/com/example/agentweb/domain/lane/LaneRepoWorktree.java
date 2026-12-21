package com.example.agentweb.domain.lane;

import lombok.Getter;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Per-repository worktree metadata owned by a {@link LaneWorkspace}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Getter
public final class LaneRepoWorktree {

    private final String id;
    private final String laneId;
    private final String serviceId;
    private final String repoPath;
    private final String baseRef;
    private final String baseCommit;
    private final String branchName;
    private final String worktreePath;
    private final Integer allocatedPort;
    private final String envFileWritten;
    private final List<String> envKeys;
    private final Instant createdAt;

    private LaneRepoWorktree(Builder builder) {
        this.id = requireNonBlank(builder.id, "id");
        this.laneId = requireNonBlank(builder.laneId, "laneId");
        this.serviceId = requireNonBlank(builder.serviceId, "serviceId");
        this.repoPath = requireNonBlank(builder.repoPath, "repoPath");
        this.baseRef = requireNonBlank(builder.baseRef, "baseRef");
        this.baseCommit = requireNonBlank(builder.baseCommit, "baseCommit");
        this.branchName = requireNonBlank(builder.branchName, "branchName");
        this.worktreePath = requireNonBlank(builder.worktreePath, "worktreePath");
        this.allocatedPort = builder.allocatedPort;
        this.envFileWritten = (builder.envFileWritten == null || builder.envFileWritten.isBlank())
                ? null : builder.envFileWritten.trim();
        this.envKeys = builder.envKeys == null ? List.of() : List.copyOf(builder.envKeys);
        this.createdAt = Objects.requireNonNull(builder.createdAt, "createdAt must not be null");
    }

    /**
     * Creates a new builder for {@link LaneRepoWorktree}.
     *
     * @return builder instance
     */
    public static Builder builder() {
        return new Builder();
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    /**
     * Fluent builder for {@link LaneRepoWorktree}.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    public static final class Builder {

        private String id;
        private String laneId;
        private String serviceId;
        private String repoPath;
        private String baseRef;
        private String baseCommit;
        private String branchName;
        private String worktreePath;
        private Integer allocatedPort;
        private String envFileWritten;
        private List<String> envKeys;
        private Instant createdAt;

        /**
         * Sets {@code id}.
         *
         * @param value row ID
         * @return this builder
         */
        public Builder id(String value) {
            this.id = value;
            return this;
        }

        /**
         * Sets {@code laneId}.
         *
         * @param value owning lane ID
         * @return this builder
         */
        public Builder laneId(String value) {
            this.laneId = value;
            return this;
        }

        /**
         * Sets {@code serviceId}.
         *
         * @param value service or repo ID
         * @return this builder
         */
        public Builder serviceId(String value) {
            this.serviceId = value;
            return this;
        }

        /**
         * Sets {@code repoPath}.
         *
         * @param value main repo absolute path
         * @return this builder
         */
        public Builder repoPath(String value) {
            this.repoPath = value;
            return this;
        }

        /**
         * Sets {@code baseRef}.
         *
         * @param value base branch reference
         * @return this builder
         */
        public Builder baseRef(String value) {
            this.baseRef = value;
            return this;
        }

        /**
         * Sets {@code baseCommit}.
         *
         * @param value base commit OID
         * @return this builder
         */
        public Builder baseCommit(String value) {
            this.baseCommit = value;
            return this;
        }

        /**
         * Sets {@code branchName}.
         *
         * @param value lane branch name
         * @return this builder
         */
        public Builder branchName(String value) {
            this.branchName = value;
            return this;
        }

        /**
         * Sets {@code worktreePath}.
         *
         * @param value worktree directory path
         * @return this builder
         */
        public Builder worktreePath(String value) {
            this.worktreePath = value;
            return this;
        }

        /**
         * Sets {@code allocatedPort}.
         *
         * @param value allocated port
         * @return this builder
         */
        public Builder allocatedPort(Integer value) {
            this.allocatedPort = value;
            return this;
        }

        /**
         * Sets {@code envFileWritten}.
         *
         * @param value written env file path
         * @return this builder
         */
        public Builder envFileWritten(String value) {
            this.envFileWritten = value;
            return this;
        }

        /**
         * Sets {@code envKeys}.
         *
         * @param value written env key names
         * @return this builder
         */
        public Builder envKeys(List<String> value) {
            this.envKeys = value;
            return this;
        }

        /**
         * Sets {@code createdAt}.
         *
         * @param value creation timestamp
         * @return this builder
         */
        public Builder createdAt(Instant value) {
            this.createdAt = value;
            return this;
        }

        /**
         * Builds and validates the record.
         *
         * @return worktree descriptor
         */
        public LaneRepoWorktree build() {
            return new LaneRepoWorktree(this);
        }
    }
}
