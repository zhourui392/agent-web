package com.example.agentweb.app.orchestration;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * Dual-track failure classifier separating transient environment failures (429,
 * timeouts, network resets, CLI start glitches) from deterministic logic gate
 * failures so environment flakiness never consumes logical rework budgets (D-07).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowFailureClassifier {

    private static final List<String> ENV_CODE_TOKENS = List.of(
            "429", "RATE_LIMIT", "TOO_MANY_REQUESTS", "TIMEOUT", "TIMED_OUT",
            "CONNECTION_RESET", "ECONNRESET", "ECONNREFUSED", "NETWORK",
            "CLI_START_FAILED", "DELEGATION_START_FAILED", "SERVICE_UNAVAILABLE",
            "502", "503", "504", "OVERLOADED", "TEMPORARILY_UNAVAILABLE"
    );
    private static final List<String> ENV_MESSAGE_TOKENS = List.of(
            "429", "rate limit", "too many requests", "timed out", "connection reset",
            "econnreset", "socket hang up", "temporarily unavailable", "overloaded",
            "bad gateway", "service unavailable", "gateway timeout"
    );

    /**
     * Classifies whether a failure should be routed to the transient environment
     * backoff track rather than counting against logical rejection caps.
     *
     * @param errorCode machine-readable failure code (may be {@code null})
     * @param message   failure detail or stderr summary (may be {@code null})
     * @return {@code true} for transient environment failures; {@code false} for logic failures
     */
    public boolean isEnvironmentFailure(String errorCode, String message) {
        if (errorCode != null && !errorCode.isBlank()) {
            String upper = errorCode.trim().toUpperCase(Locale.ROOT);
            for (String token : ENV_CODE_TOKENS) {
                if (upper.contains(token)) {
                    return true;
                }
            }
        }
        if (message != null && !message.isBlank()) {
            String lower = message.trim().toLowerCase(Locale.ROOT);
            for (String token : ENV_MESSAGE_TOKENS) {
                if (lower.contains(token)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Classifies a failure into a typed {@link FailureTrack}.
     *
     * @param errorCode machine-readable failure code
     * @param message   failure detail message
     * @return {@link FailureTrack#ENVIRONMENT} or {@link FailureTrack#LOGIC}
     */
    public FailureTrack classify(String errorCode, String message) {
        return isEnvironmentFailure(errorCode, message) ? FailureTrack.ENVIRONMENT : FailureTrack.LOGIC;
    }

    /**
     * Dual-track failure category.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    public enum FailureTrack {
        /** Transient infrastructure/provider glitch — does not consume logic retry budget. */
        ENVIRONMENT,
        /** Deterministic review, test, scope, or schema rejection. */
        LOGIC
    }
}
