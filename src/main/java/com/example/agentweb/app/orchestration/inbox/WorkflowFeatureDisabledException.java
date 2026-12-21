package com.example.agentweb.app.orchestration.inbox;

/**
 * Raised when the state-machine orchestration feature flag is disabled (HTTP 503).
 *
 * @author zhourui
 * @since 2026-12-20
 */
public class WorkflowFeatureDisabledException extends RuntimeException {

    /**
     * Creates a feature-disabled exception.
     *
     * @param message diagnostic summary
     */
    public WorkflowFeatureDisabledException(String message) {
        super(message);
    }
}
