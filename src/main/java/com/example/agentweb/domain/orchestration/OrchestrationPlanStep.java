package com.example.agentweb.domain.orchestration;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Immutable step value object inside an {@link OrchestrationPlan}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Getter
@EqualsAndHashCode
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonDeserialize(builder = OrchestrationPlanStep.Builder.class)
public final class OrchestrationPlanStep {

    /** Default synthetic role mention used for user-controlled {@code APPROVAL_GATE} steps. */
    public static final String GATE_ROLE_MENTION = "user-gate";
    /** Maximum allowed title length. */
    public static final int MAX_TITLE_LENGTH = 200;
    /** Maximum allowed description length. */
    public static final int MAX_DESCRIPTION_LENGTH = 1000;
    /** Maximum allowed role mention length. */
    public static final int MAX_ROLE_LENGTH = 128;
    /** Maximum number of file scope or dependency entries per step. */
    public static final int MAX_FILE_SCOPE = 30;
    private static final Pattern STEP_ID_PATTERN = Pattern.compile("[a-zA-Z0-9._-]{1,64}");

    private final String stepId;
    private final String title;
    private final String description;
    private final String roleMention;
    private final PlanStepType stepType;
    private final List<String> dependsOn;
    private final List<String> fileScope;
    private final List<String> deniedPaths;
    private final Map<String, Object> metadata;
    private final int stageIndex;

    private OrchestrationPlanStep(Builder builder) {
        this.stepId = requireStepId(builder.stepId);
        this.title = requireText(builder.title, "title", MAX_TITLE_LENGTH);
        this.description = normalizeOptional(builder.description, MAX_DESCRIPTION_LENGTH);
        this.stepType = builder.stepType == null ? PlanStepType.TASK : builder.stepType;
        String resolvedRole = this.stepType == PlanStepType.APPROVAL_GATE
                && (builder.roleMention == null || builder.roleMention.trim().isEmpty())
                ? GATE_ROLE_MENTION : builder.roleMention;
        this.roleMention = requireText(resolvedRole, "roleMention", MAX_ROLE_LENGTH);
        this.dependsOn = normalizeList(builder.dependsOn, MAX_FILE_SCOPE, "dependsOn");
        this.fileScope = normalizeList(builder.fileScope, MAX_FILE_SCOPE, "fileScope");
        this.deniedPaths = normalizeList(builder.deniedPaths, MAX_FILE_SCOPE, "deniedPaths");
        this.metadata = builder.metadata == null || builder.metadata.isEmpty()
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(builder.metadata));
        if (builder.stageIndex < 1) {
            throw new IllegalArgumentException("stageIndex must be >= 1");
        }
        this.stageIndex = builder.stageIndex;
    }

    /**
     * Returns whether this step represents a user approval checkpoint gate.
     *
     * @return {@code true} for {@link PlanStepType#APPROVAL_GATE}
     */
    @JsonIgnore
    public boolean isApprovalGate() {
        return stepType == PlanStepType.APPROVAL_GATE;
    }

    /**
     * Creates a step builder initialized with default {@code stageIndex = 1}.
     *
     * @return new builder instance
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a copy of this step with the computed topological {@code stageIndex}.
     *
     * @param computedStage 1-based stage index
     * @return new immutable step instance
     */
    public OrchestrationPlanStep withStageIndex(int computedStage) {
        return builder()
                .stepId(stepId)
                .title(title)
                .description(description)
                .roleMention(roleMention)
                .stepType(stepType)
                .dependsOn(dependsOn)
                .fileScope(fileScope)
                .deniedPaths(deniedPaths)
                .metadata(metadata)
                .stageIndex(computedStage)
                .build();
    }

    private static String requireStepId(String raw) {
        if (raw == null || !STEP_ID_PATTERN.matcher(raw.trim()).matches()) {
            throw new IllegalArgumentException("Invalid stepId: " + raw);
        }
        return raw.trim();
    }

    private static String requireText(String raw, String field, int maxLength) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        String trimmed = raw.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    private static String normalizeOptional(String raw, int maxLength) {
        if (raw == null || raw.trim().isEmpty()) {
            return "";
        }
        String trimmed = raw.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    private static List<String> normalizeList(List<String> raw, int maxSize, String field) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String item : raw) {
            if (item != null && !item.trim().isEmpty()) {
                unique.add(item.trim());
            }
        }
        if (unique.size() > maxSize) {
            throw new IllegalArgumentException(field + " exceeds max limit: " + maxSize);
        }
        return Collections.unmodifiableList(new ArrayList<>(unique));
    }

    /**
     * Mutable builder for {@link OrchestrationPlanStep} (also used by Jackson).
     *
     * @author zhourui
     * @since 2026-12-20
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPOJOBuilder(withPrefix = "")
    public static final class Builder {

        private String stepId;
        private String title;
        private String description = "";
        private String roleMention;
        private PlanStepType stepType = PlanStepType.TASK;
        private List<String> dependsOn = Collections.emptyList();
        private List<String> fileScope = Collections.emptyList();
        private List<String> deniedPaths = Collections.emptyList();
        private Map<String, Object> metadata = Collections.emptyMap();
        private int stageIndex = 1;

        private Builder() {
        }

        /**
         * Sets the step identifier.
         *
         * @param value step identifier
         * @return this builder
         */
        public Builder stepId(String value) {
            this.stepId = value;
            return this;
        }

        /**
         * Sets the step title.
         *
         * @param value step title
         * @return this builder
         */
        public Builder title(String value) {
            this.title = value;
            return this;
        }

        /**
         * Sets the optional description.
         *
         * @param value description text
         * @return this builder
         */
        public Builder description(String value) {
            this.description = value;
            return this;
        }

        /**
         * Sets the target role mention name.
         *
         * @param value role mention name
         * @return this builder
         */
        public Builder roleMention(String value) {
            this.roleMention = value;
            return this;
        }

        /**
         * Sets the step execution type ({@code TASK} or {@code APPROVAL_GATE}).
         *
         * @param value step type
         * @return this builder
         */
        public Builder stepType(PlanStepType value) {
            this.stepType = value;
            return this;
        }

        /**
         * Sets paths explicitly forbidden from modification in this step.
         *
         * @param value denied relative path or glob list
         * @return this builder
         */
        public Builder deniedPaths(List<String> value) {
            this.deniedPaths = value;
            return this;
        }

        /**
         * Sets the upstream step dependencies.
         *
         * @param value upstream step IDs
         * @return this builder
         */
        public Builder dependsOn(List<String> value) {
            this.dependsOn = value;
            return this;
        }

        /**
         * Sets the expected file or directory scope.
         *
         * @param value file scope entries
         * @return this builder
         */
        public Builder fileScope(List<String> value) {
            this.fileScope = value;
            return this;
        }

        /**
         * Sets optional extensible metadata stored alongside this plan step.
         *
         * @param value extensible metadata map
         * @return this builder
         */
        public Builder metadata(Map<String, Object> value) {
            this.metadata = value;
            return this;
        }

        /**
         * Sets the computed 1-based stage index.
         *
         * @param value 1-based stage index
         * @return this builder
         */
        public Builder stageIndex(int value) {
            this.stageIndex = value;
            return this;
        }

        /**
         * Builds and validates the immutable {@link OrchestrationPlanStep}.
         *
         * @return validated step value object
         */
        public OrchestrationPlanStep build() {
            return new OrchestrationPlanStep(this);
        }
    }
}
