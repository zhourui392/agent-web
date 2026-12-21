package com.example.agentweb.domain.orchestration;

/**
 * Approval checkpoint state for an {@link PlanStepType#APPROVAL_GATE} step.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public enum PlanStepCheckpointStatus {
    NOT_REQUESTED,
    PENDING_APPROVAL,
    APPROVED,
    REJECTED
}
