package com.example.agentweb.domain.orchestration;

/**
 * Approval status for an {@link OrchestrationPlan}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public enum PlanApprovalStatus {
    NOT_REQUIRED,
    PENDING_APPROVAL,
    APPROVED,
    REJECTED
}
