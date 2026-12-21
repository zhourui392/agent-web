package com.example.agentweb.domain.orchestration;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable append-only event record persisted in {@code orchestration_plan_event}
 * for resumable SSE replay via {@code Last-Event-ID}.
 *
 * @param planId      owning orchestration plan ID
 * @param seq         strictly monotonic per-plan sequence number starting at 1
 * @param eventType   SSE event name (e.g. {@code workflow_state_changed})
 * @param payloadJson JSON event payload
 * @param createdAt   event creation timestamp
 * @author zhourui
 * @since 2026-12-20
 */
public record WorkflowPlanEvent(
        String planId,
        long seq,
        String eventType,
        String payloadJson,
        Instant createdAt) {

    /** Validates event invariants. */
    public WorkflowPlanEvent {
        if (planId == null || planId.trim().isEmpty()) {
            throw new IllegalArgumentException("planId must not be blank");
        }
        if (seq <= 0) {
            throw new IllegalArgumentException("seq must be > 0");
        }
        if (eventType == null || eventType.trim().isEmpty()) {
            throw new IllegalArgumentException("eventType must not be blank");
        }
        planId = planId.trim();
        eventType = eventType.trim();
        payloadJson = payloadJson == null ? "{}" : payloadJson;
        createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }
}
