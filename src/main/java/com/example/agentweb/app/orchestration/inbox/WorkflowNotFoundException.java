package com.example.agentweb.app.orchestration.inbox;

/**
 * Raised when a workflow plan does not exist or is hidden by ownership isolation (HTTP 404).
 *
 * @author zhourui
 * @since 2026-12-20
 */
public class WorkflowNotFoundException extends RuntimeException {

    /**
     * Creates a not-found exception.
     *
     * @param message diagnostic summary
     */
    public WorkflowNotFoundException(String message) {
        super(message);
    }
}
