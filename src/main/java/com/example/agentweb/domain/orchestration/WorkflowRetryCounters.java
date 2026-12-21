package com.example.agentweb.domain.orchestration;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Dual-track per-phase retry counters separating transient environment failures
 * from logical gate rejection rounds (D-07).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Getter
@EqualsAndHashCode
@JsonIgnoreProperties(ignoreUnknown = true)
public final class WorkflowRetryCounters {

    /** Maximum logical rework rounds for design verification. */
    public static final int MAX_DESIGN_RETRIES = 2;
    /** Maximum logical rework rounds for unit code review. */
    public static final int MAX_UNIT_REVIEW_RETRIES = 2;
    /** Maximum logical fix rounds for tiered test verification. */
    public static final int MAX_TEST_RETRIES = 3;
    private static final int DEFAULT_LOGIC_LIMIT = 2;

    private final Map<String, Integer> logicRetries;
    private final Map<String, Integer> envRetries;

    /**
     * Constructs immutable retry counters.
     *
     * @param logicRetries logical rejection counts per phase
     * @param envRetries   transient environment retry counts per phase
     */
    @JsonCreator
    public WorkflowRetryCounters(
            @JsonProperty("logicRetries") Map<String, Integer> logicRetries,
            @JsonProperty("envRetries") Map<String, Integer> envRetries) {
        this.logicRetries = immutableCopy(logicRetries);
        this.envRetries = immutableCopy(envRetries);
    }

    /**
     * Returns an empty counter set.
     *
     * @return empty {@link WorkflowRetryCounters}
     */
    public static WorkflowRetryCounters empty() {
        return new WorkflowRetryCounters(Collections.emptyMap(), Collections.emptyMap());
    }

    /**
     * Records a retry attempt on the given phase without mixing environment and logic tracks.
     *
     * @param phase        phase key (e.g. {@code DESIGN_VERIFYING})
     * @param isEnvFailure {@code true} for transient env failures (429/timeout/network)
     * @return updated immutable counter snapshot
     */
    public WorkflowRetryCounters recordAttempt(String phase, boolean isEnvFailure) {
        String key = normalizePhase(phase);
        if (isEnvFailure) {
            Map<String, Integer> nextEnv = new LinkedHashMap<>(envRetries);
            nextEnv.put(key, nextEnv.getOrDefault(key, 0) + 1);
            return new WorkflowRetryCounters(logicRetries, nextEnv);
        }
        Map<String, Integer> nextLogic = new LinkedHashMap<>(logicRetries);
        nextLogic.put(key, nextLogic.getOrDefault(key, 0) + 1);
        return new WorkflowRetryCounters(nextLogic, envRetries);
    }

    /**
     * Resets both logical and environment retry counters for a phase.
     *
     * @param phase phase key to reset
     * @return updated immutable counter snapshot
     */
    public WorkflowRetryCounters resetPhase(String phase) {
        String key = normalizePhase(phase);
        Map<String, Integer> nextLogic = new LinkedHashMap<>(logicRetries);
        Map<String, Integer> nextEnv = new LinkedHashMap<>(envRetries);
        nextLogic.remove(key);
        nextEnv.remove(key);
        return new WorkflowRetryCounters(nextLogic, nextEnv);
    }

    /**
     * Returns logical rejection count for the given phase.
     *
     * @param phase phase key
     * @return logical retry count
     */
    public int logicRetriesFor(String phase) {
        return logicRetries.getOrDefault(normalizePhase(phase), 0);
    }

    /**
     * Returns transient environment retry count for the given phase.
     *
     * @param phase phase key
     * @return environment retry count
     */
    public int envRetriesFor(String phase) {
        return envRetries.getOrDefault(normalizePhase(phase), 0);
    }

    /**
     * Returns whether the phase logical retry count has strictly exceeded its cap.
     *
     * @param phase phase key
     * @return {@code true} when exceeded
     */
    public boolean hasExceededLogicLimit(String phase) {
        String key = normalizePhase(phase);
        return logicRetries.getOrDefault(key, 0) > logicLimitFor(key);
    }

    /**
     * Returns the configured maximum logical retry rounds for a phase.
     *
     * @param phase phase key
     * @return max logical retry rounds
     */
    public static int logicLimitFor(String phase) {
        if (phase == null) {
            return DEFAULT_LOGIC_LIMIT;
        }
        return switch (phase.trim()) {
            case "DESIGNING", "DESIGN_VERIFYING" -> MAX_DESIGN_RETRIES;
            case "EXECUTING_UNITS" -> MAX_UNIT_REVIEW_RETRIES;
            case "TESTING_VERIFYING" -> MAX_TEST_RETRIES;
            default -> DEFAULT_LOGIC_LIMIT;
        };
    }

    private static String normalizePhase(String phase) {
        if (phase == null || phase.trim().isEmpty()) {
            throw new IllegalArgumentException("phase must not be blank");
        }
        return phase.trim();
    }

    private static Map<String, Integer> immutableCopy(Map<String, Integer> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Integer> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : raw.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().trim().isEmpty() && entry.getValue() != null) {
                copy.put(entry.getKey().trim(), Math.max(0, entry.getValue()));
            }
        }
        return Collections.unmodifiableMap(copy);
    }
}
