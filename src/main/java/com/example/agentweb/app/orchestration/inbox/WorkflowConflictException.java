package com.example.agentweb.app.orchestration.inbox;

import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowMergeResult;

import java.util.List;

/**
 * Raised on stale {@code expectedVersion}, illegal state transition, or merge conflicts (HTTP 409).
 *
 * @author zhourui
 * @since 2026-12-20
 */
public class WorkflowConflictException extends RuntimeException {

    private final List<WorkflowMergeResult> mergeResults;

    /**
     * Creates a conflict exception without merge details.
     *
     * @param message diagnostic summary
     */
    public WorkflowConflictException(String message) {
        this(message, List.of());
    }

    /**
     * Creates a conflict exception carrying per-repository merge outcomes.
     *
     * @param message      diagnostic summary
     * @param mergeResults merge outcomes
     */
    public WorkflowConflictException(String message, List<WorkflowMergeResult> mergeResults) {
        super(message);
        this.mergeResults = mergeResults == null ? List.of() : List.copyOf(mergeResults);
    }

    /**
     * Returns optional merge results associated with this conflict.
     *
     * @return immutable list of merge results
     */
    public List<WorkflowMergeResult> getMergeResults() {
        return mergeResults;
    }
}
