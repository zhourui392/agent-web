package com.example.agentweb.domain.orchestration;

import java.time.Instant;
import java.util.List;

/**
 * Write-side repository for append-only {@link WorkflowPlanEvent} streams.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public interface OrchestrationPlanEventRepository {

    /**
     * Appends a new event with the next monotonic sequence number for the plan
     * and advances {@code agent_orchestration_plan.last_event_seq}.
     *
     * @param planId      owning plan ID
     * @param eventType   SSE event name
     * @param payloadJson JSON payload string
     * @param createdAt   event timestamp
     * @return persisted event including assigned {@code seq}
     */
    WorkflowPlanEvent append(String planId, String eventType, String payloadJson, Instant createdAt);

    /**
     * Loads events strictly after {@code afterSeq} ordered by {@code seq ASC}.
     *
     * @param planId   owning plan ID
     * @param afterSeq exclusive cursor from {@code Last-Event-ID}
     * @param limit    maximum number of events to return
     * @return ordered event slice
     */
    List<WorkflowPlanEvent> findAfterSeq(String planId, long afterSeq, int limit);

    /**
     * Returns the latest persisted event sequence number for a plan, or {@code 0} if none exist.
     *
     * @param planId owning plan ID
     * @return latest sequence number
     */
    long findLatestSeq(String planId);
}
