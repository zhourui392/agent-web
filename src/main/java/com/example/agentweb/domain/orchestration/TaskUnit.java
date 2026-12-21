package com.example.agentweb.domain.orchestration;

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
 * Atomic implementation unit produced during {@code SPLITTING_TASKS} for isolated execution
 * inside a task {@code LaneWorkspace}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Getter
@EqualsAndHashCode
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonDeserialize(builder = TaskUnit.Builder.class)
public final class TaskUnit {

    private static final String DEFAULT_ROLE = "aiflow-coder";
    private static final String KEY_REPOS = "repos";
    private static final String KEY_VERIFY_COMMANDS = "verifyCommands";
    private static final Pattern UNIT_ID_PATTERN = Pattern.compile("[a-zA-Z0-9._-]{1,64}");

    private final String unitId;
    private final String title;
    private final String description;
    private final String roleMention;
    private final List<String> dependsOn;
    private final List<String> repos;
    private final List<String> fileScope;
    private final List<String> deniedPaths;
    private final List<String> verifyCommands;
    private final int stageIndex;

    private TaskUnit(Builder builder) {
        this.unitId = requireUnitId(builder.unitId);
        this.title = requireText(builder.title, "title");
        this.description = builder.description == null ? "" : builder.description.trim();
        this.roleMention = (builder.roleMention == null || builder.roleMention.trim().isEmpty())
                ? DEFAULT_ROLE : builder.roleMention.trim();
        this.dependsOn = immutableDistinct(builder.dependsOn);
        this.repos = immutableDistinct(builder.repos);
        this.fileScope = immutableDistinct(builder.fileScope);
        this.deniedPaths = immutableDistinct(builder.deniedPaths);
        this.verifyCommands = immutableDistinct(builder.verifyCommands);
        if (builder.stageIndex < 1) {
            throw new IllegalArgumentException("stageIndex must be >= 1");
        }
        this.stageIndex = builder.stageIndex;
    }

    /**
     * Creates a new builder with default {@code stageIndex = 1}.
     *
     * @return new builder instance
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Converts this unit into an {@link OrchestrationPlanStep} for storage inside
     * {@code agent_orchestration_plan.steps_json} and reuse of DAG validation.
     *
     * @return equivalent plan step
     */
    public OrchestrationPlanStep toPlanStep() {
        Map<String, Object> meta = new LinkedHashMap<>();
        if (!repos.isEmpty()) {
            meta.put(KEY_REPOS, repos);
        }
        if (!verifyCommands.isEmpty()) {
            meta.put(KEY_VERIFY_COMMANDS, verifyCommands);
        }
        return OrchestrationPlanStep.builder()
                .stepId(unitId)
                .title(title)
                .description(description)
                .roleMention(roleMention)
                .dependsOn(dependsOn)
                .fileScope(fileScope)
                .deniedPaths(deniedPaths)
                .metadata(meta)
                .stageIndex(stageIndex)
                .build();
    }

    /**
     * Converts a stored {@link OrchestrationPlanStep} back into a {@link TaskUnit}.
     *
     * @param step stored plan step
     * @return task unit value object
     */
    public static TaskUnit fromPlanStep(OrchestrationPlanStep step) {
        Map<String, Object> meta = step.getMetadata();
        return builder()
                .unitId(step.getStepId())
                .title(step.getTitle())
                .description(step.getDescription())
                .roleMention(step.getRoleMention())
                .dependsOn(step.getDependsOn())
                .repos(extractStringList(meta.get(KEY_REPOS)))
                .fileScope(step.getFileScope())
                .deniedPaths(step.getDeniedPaths())
                .verifyCommands(extractStringList(meta.get(KEY_VERIFY_COMMANDS)))
                .stageIndex(step.getStageIndex())
                .build();
    }

    private static List<String> extractStringList(Object raw) {
        if (!(raw instanceof List<?> items)) {
            return List.of();
        }
        List<String> result = new ArrayList<>(items.size());
        for (Object item : items) {
            if (item != null && !item.toString().trim().isEmpty()) {
                result.add(item.toString().trim());
            }
        }
        return result;
    }

    private static String requireUnitId(String raw) {
        if (raw == null || !UNIT_ID_PATTERN.matcher(raw.trim()).matches()) {
            throw new IllegalArgumentException("Invalid unitId: " + raw);
        }
        return raw.trim();
    }

    private static String requireText(String raw, String field) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return raw.trim();
    }

    private static List<String> immutableDistinct(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String item : raw) {
            if (item != null && !item.trim().isEmpty()) {
                unique.add(item.trim());
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(unique));
    }

    /**
     * Mutable builder for {@link TaskUnit} (also used by Jackson).
     *
     * @author zhourui
     * @since 2026-12-20
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPOJOBuilder(withPrefix = "")
    public static final class Builder {
        private String unitId;
        private String title;
        private String description = "";
        private String roleMention = DEFAULT_ROLE;
        private List<String> dependsOn = List.of();
        private List<String> repos = List.of();
        private List<String> fileScope = List.of();
        private List<String> deniedPaths = List.of();
        private List<String> verifyCommands = List.of();
        private int stageIndex = 1;

        /**
         * Sets unit identifier.
         *
         * @param value unit ID
         * @return this builder
         */
        public Builder unitId(String value) {
            this.unitId = value;
            return this;
        }

        /**
         * Sets unit title.
         *
         * @param value title
         * @return this builder
         */
        public Builder title(String value) {
            this.title = value;
            return this;
        }

        /**
         * Sets unit description.
         *
         * @param value description
         * @return this builder
         */
        public Builder description(String value) {
            this.description = value;
            return this;
        }

        /**
         * Sets target role mention.
         *
         * @param value role mention
         * @return this builder
         */
        public Builder roleMention(String value) {
            this.roleMention = value;
            return this;
        }

        /**
         * Sets upstream dependency unit IDs.
         *
         * @param value unit IDs
         * @return this builder
         */
        public Builder dependsOn(List<String> value) {
            this.dependsOn = value;
            return this;
        }

        /**
         * Sets target repository IDs.
         *
         * @param value repo list
         * @return this builder
         */
        public Builder repos(List<String> value) {
            this.repos = value;
            return this;
        }

        /**
         * Sets allowed file scope patterns.
         *
         * @param value file patterns
         * @return this builder
         */
        public Builder fileScope(List<String> value) {
            this.fileScope = value;
            return this;
        }

        /**
         * Sets denied path patterns.
         *
         * @param value denied patterns
         * @return this builder
         */
        public Builder deniedPaths(List<String> value) {
            this.deniedPaths = value;
            return this;
        }

        /**
         * Sets unit-level verification commands.
         *
         * @param value command list
         * @return this builder
         */
        public Builder verifyCommands(List<String> value) {
            this.verifyCommands = value;
            return this;
        }

        /**
         * Sets topological stage index.
         *
         * @param value 1-based stage
         * @return this builder
         */
        public Builder stageIndex(int value) {
            this.stageIndex = value;
            return this;
        }

        /**
         * Builds the immutable task unit.
         *
         * @return validated {@link TaskUnit}
         */
        public TaskUnit build() {
            return new TaskUnit(this);
        }
    }
}
