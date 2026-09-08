package com.example.agentweb.domain.workbench.stage;

import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.shared.DomainText;
import com.example.agentweb.domain.workbench.RunMode;
import lombok.EqualsAndHashCode;
import lombok.Getter;

/**
 * Stage 冻结的可选运行默认值；空对象表示沿用现有 Run 参数行为。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
@EqualsAndHashCode
public final class StageExecutionDefaults {

    private final RunMode runMode;
    private final String profileId;
    private final String model;
    private final String reasoningEffort;

    private StageExecutionDefaults(
            RunMode runMode, String profileId, String model,
            String reasoningEffort) {
        this.runMode = runMode;
        this.profileId = optional(profileId, "Stage execution default profile id", 160);
        this.model = optional(model, "Stage execution default model", 160);
        this.reasoningEffort = optional(
                reasoningEffort, "Stage execution default reasoning effort", 64);
    }

    public static StageExecutionDefaults of(
            RunMode runMode, String profileId, String model,
            String reasoningEffort) {
        return new StageExecutionDefaults(
                runMode, profileId, model, reasoningEffort);
    }

    public void appendCanonical(StringBuilder canonical) {
        CanonicalHashing.appendFramed(
                canonical, "executionDefaultsPresent", true);
        CanonicalHashing.appendFramed(
                canonical, "runMode", runMode == null ? "" : runMode.name());
        CanonicalHashing.appendFramed(
                canonical, "profileId", profileId == null ? "" : profileId);
        CanonicalHashing.appendFramed(
                canonical, "model", model == null ? "" : model);
        CanonicalHashing.appendFramed(
                canonical, "reasoningEffort",
                reasoningEffort == null ? "" : reasoningEffort);
    }

    public static void appendCanonicalOrAbsent(
            StringBuilder canonical, StageExecutionDefaults defaults) {
        if (defaults == null) {
            CanonicalHashing.appendFramed(
                    canonical, "executionDefaultsPresent", false);
            return;
        }
        defaults.appendCanonical(canonical);
    }

    public void requireAllowedBy(java.util.Set<RunMode> allowedRunModes) {
        if (runMode == null) {
            return;
        }
        if (allowedRunModes == null || !allowedRunModes.contains(runMode)) {
            throw new IllegalArgumentException(
                    "Stage execution default RunMode is not allowed");
        }
    }

    private static String optional(String value, String name, int maximumLength) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return DomainText.require(value, name, maximumLength);
    }
}
