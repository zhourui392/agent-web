package com.example.agentweb.domain.orchestration;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable checkpoint state recorded for a step-level {@code APPROVAL_GATE}
 * inside an {@link OrchestrationPlan}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Getter
@EqualsAndHashCode
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonDeserialize(builder = PlanStepCheckpoint.Builder.class)
public final class PlanStepCheckpoint {

    /** Maximum checkpoint summary characters. */
    public static final int MAX_SUMMARY_LENGTH = 2000;
    /** Maximum decision comment characters. */
    public static final int MAX_COMMENT_LENGTH = 1000;
    /** Maximum artifact pointers attached to a gate request. */
    public static final int MAX_ARTIFACTS = 30;

    private final String stepId;
    private final PlanStepCheckpointStatus status;
    private final String summary;
    private final List<String> artifacts;
    private final String decisionComment;
    private final Instant requestedAt;
    private final Instant decidedAt;

    private PlanStepCheckpoint(Builder builder) {
        this.stepId = requireStepId(builder.stepId);
        this.status = builder.status == null
                ? PlanStepCheckpointStatus.NOT_REQUESTED : builder.status;
        this.summary = normalizeOptional(builder.summary, MAX_SUMMARY_LENGTH);
        this.artifacts = normalizeArtifacts(builder.artifacts);
        this.decisionComment = normalizeNullable(builder.decisionComment, MAX_COMMENT_LENGTH);
        this.requestedAt = builder.requestedAt;
        this.decidedAt = builder.decidedAt;
    }

    /**
     * Creates a new builder.
     *
     * @return builder instance
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Creates a pending checkpoint waiting for user confirmation.
     *
     * @param stepId    gate step ID
     * @param summary   summary of upstream results for review
     * @param artifacts optional artifact file paths or identifiers
     * @param now       request timestamp
     * @return pending checkpoint instance
     */
    public static PlanStepCheckpoint pending(String stepId,
                                             String summary,
                                             List<String> artifacts,
                                             Instant now) {
        return builder()
                .stepId(stepId)
                .status(PlanStepCheckpointStatus.PENDING_APPROVAL)
                .summary(summary)
                .artifacts(artifacts)
                .requestedAt(Objects.requireNonNull(now, "now"))
                .build();
    }

    /**
     * Returns an approved copy of this checkpoint.
     *
     * @param comment optional user comment
     * @param now     decision timestamp
     * @return approved checkpoint
     */
    public PlanStepCheckpoint approve(String comment, Instant now) {
        requirePending();
        return decide(PlanStepCheckpointStatus.APPROVED, comment, now);
    }

    /**
     * Returns a rejected copy of this checkpoint.
     *
     * @param comment optional rejection note
     * @param now     decision timestamp
     * @return rejected checkpoint
     */
    public PlanStepCheckpoint reject(String comment, Instant now) {
        requirePending();
        return decide(PlanStepCheckpointStatus.REJECTED, comment, now);
    }

    private PlanStepCheckpoint decide(PlanStepCheckpointStatus next, String comment, Instant now) {
        return builder()
                .stepId(stepId)
                .status(next)
                .summary(summary)
                .artifacts(artifacts)
                .decisionComment(comment)
                .requestedAt(requestedAt)
                .decidedAt(Objects.requireNonNull(now, "now"))
                .build();
    }

    private void requirePending() {
        if (status != PlanStepCheckpointStatus.PENDING_APPROVAL) {
            throw new IllegalStateException(
                    "Step checkpoint is not waiting for approval: " + stepId + " (" + status + ")");
        }
    }

    private static String requireStepId(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException("checkpoint stepId must not be blank");
        }
        return raw.trim();
    }

    private static String normalizeOptional(String raw, int max) {
        String normalized = normalizeNullable(raw, max);
        return normalized == null ? "" : normalized;
    }

    private static String normalizeNullable(String raw, int max) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    private static List<String> normalizeArtifacts(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String item : raw) {
            if (item != null && !item.trim().isEmpty()) {
                unique.add(item.trim());
            }
        }
        if (unique.size() > MAX_ARTIFACTS) {
            throw new IllegalArgumentException("checkpoint artifacts exceed max limit: " + MAX_ARTIFACTS);
        }
        return Collections.unmodifiableList(new ArrayList<>(unique));
    }

    /**
     * Mutable builder for {@link PlanStepCheckpoint}.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    @JsonPOJOBuilder(withPrefix = "")
    public static final class Builder {

        private String stepId;
        private PlanStepCheckpointStatus status = PlanStepCheckpointStatus.NOT_REQUESTED;
        private String summary = "";
        private List<String> artifacts = Collections.emptyList();
        private String decisionComment;
        private Instant requestedAt;
        private Instant decidedAt;

        private Builder() {
        }

        /**
         * Sets the gate step ID.
         * @param value step ID
         * @return this builder
         */
        public Builder stepId(String value) {
            this.stepId = value;
            return this;
        }

        /**
         * Sets checkpoint status.
         * @param value checkpoint status
         * @return this builder
         */
        public Builder status(PlanStepCheckpointStatus value) {
            this.status = value;
            return this;
        }

        /**
         * Sets checkpoint review summary.
         * @param value summary text
         * @return this builder
         */
        public Builder summary(String value) {
            this.summary = value;
            return this;
        }

        /**
         * Sets artifact references presented at the gate.
         * @param value artifact path or ID list
         * @return this builder
         */
        public Builder artifacts(List<String> value) {
            this.artifacts = value;
            return this;
        }

        /**
         * Sets the user's decision comment.
         * @param value comment text
         * @return this builder
         */
        public Builder decisionComment(String value) {
            this.decisionComment = value;
            return this;
        }

        /**
         * Sets the request timestamp.
         * @param value request timestamp
         * @return this builder
         */
        public Builder requestedAt(Instant value) {
            this.requestedAt = value;
            return this;
        }

        /**
         * Sets the decision timestamp.
         * @param value decision timestamp
         * @return this builder
         */
        public Builder decidedAt(Instant value) {
            this.decidedAt = value;
            return this;
        }

        /**
         * Builds an immutable {@link PlanStepCheckpoint}.
         * @return checkpoint instance
         */
        public PlanStepCheckpoint build() {
            return new PlanStepCheckpoint(this);
        }
    }
}
