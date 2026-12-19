package com.example.agentweb.app.orchestration.port;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Request to allocate an isolated Git worktree for a write delegation.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public final class AllocateWorktreeRequest {

    private final String userId;
    private final String workingDir;
    private final String runId;
    private final String delegationId;
    private final List<String> targetRepos;
    private final boolean includeDirtyBaseline;

    private AllocateWorktreeRequest(Builder builder) {
        this.userId = builder.userId;
        this.workingDir = requireText(builder.workingDir, "workingDir");
        this.runId = requireText(builder.runId, "runId");
        this.delegationId = requireText(builder.delegationId, "delegationId");
        this.targetRepos = copyImmutable(builder.targetRepos);
        this.includeDirtyBaseline = builder.includeDirtyBaseline;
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
     * Returns the owning user identifier, or {@code null} for local mode.
     *
     * @return user identifier
     */
    public String getUserId() {
        return userId;
    }

    /**
     * Returns the main workspace root directory path.
     *
     * @return main workspace path
     */
    public String getWorkingDir() {
        return workingDir;
    }

    /**
     * Returns the parent run identifier.
     *
     * @return run identifier
     */
    public String getRunId() {
        return runId;
    }

    /**
     * Returns the delegation identifier.
     *
     * @return delegation identifier
     */
    public String getDelegationId() {
        return delegationId;
    }

    /**
     * Returns the optional list of target repository relative paths.
     * An empty list means all discovered repositories in the workspace.
     *
     * @return immutable target repository list
     */
    public List<String> getTargetRepos() {
        return targetRepos;
    }

    /**
     * Indicates whether tracked uncommitted changes in the main workspace should
     * be captured as an anonymous snapshot commit via {@code git stash create}.
     *
     * @return {@code true} to inherit tracked dirty changes
     */
    public boolean isIncludeDirtyBaseline() {
        return includeDirtyBaseline;
    }

    private static List<String> copyImmutable(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(new ArrayList<>(raw));
    }

    private static String requireText(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    /**
     * Mutable builder for {@link AllocateWorktreeRequest}.
     *
     * @since 2026-12-19
     */
    public static final class Builder {

        private String userId;
        private String workingDir;
        private String runId;
        private String delegationId;
        private List<String> targetRepos = Collections.emptyList();
        private boolean includeDirtyBaseline;

        private Builder() {
        }

        /**
         * Sets the owning user identifier.
         *
         * @param value user identifier, may be {@code null}
         * @return this builder
         */
        public Builder userId(String value) {
            this.userId = value;
            return this;
        }

        /**
         * Sets the main workspace directory path.
         *
         * @param value absolute path to the main workspace
         * @return this builder
         */
        public Builder workingDir(String value) {
            this.workingDir = value;
            return this;
        }

        /**
         * Sets the parent run identifier.
         *
         * @param value run identifier
         * @return this builder
         */
        public Builder runId(String value) {
            this.runId = value;
            return this;
        }

        /**
         * Sets the delegation identifier.
         *
         * @param value delegation identifier
         * @return this builder
         */
        public Builder delegationId(String value) {
            this.delegationId = value;
            return this;
        }

        /**
         * Sets the optional target repository relative paths.
         *
         * @param value target relative paths, empty for all discovered repos
         * @return this builder
         */
        public Builder targetRepos(List<String> value) {
            this.targetRepos = value;
            return this;
        }

        /**
         * Controls whether dirty tracked changes are captured as a baseline snapshot.
         *
         * @param value {@code true} to include dirty tracked baseline
         * @return this builder
         */
        public Builder includeDirtyBaseline(boolean value) {
            this.includeDirtyBaseline = value;
            return this;
        }

        /**
         * Builds a validated {@link AllocateWorktreeRequest}.
         *
         * @return immutable request
         */
        public AllocateWorktreeRequest build() {
            return new AllocateWorktreeRequest(this);
        }
    }
}
