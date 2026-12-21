package com.example.agentweb.domain.orchestration;

import java.util.List;

/**
 * Immutable snapshot describing deterministic DAG advancement status for an
 * {@link OrchestrationPlan}.
 *
 * @param revision          plan revision number
 * @param approvalStatus    current plan approval status
 * @param completedStepIds  completed task or approved gate step IDs
 * @param runningStepIds    steps currently active or pending gate decision
 * @param failedStepIds     steps whose latest attempt failed, cancelled, or was rejected
 * @param blockedStepIds    remaining steps waiting on incomplete or failed upstream dependencies
 * @param readyTaskSteps    task steps whose dependencies are satisfied and have not been dispatched
 * @param readyGateSteps    approval gate steps whose dependencies are satisfied and are ready to request
 * @param allCompleted      {@code true} when every step in the plan is complete/approved
 * @param recommendedAction concise next action token for the master agent
 * @author zhourui
 * @since 2026-12-20
 */
public record PlanAdvancementState(
        int revision,
        String approvalStatus,
        List<String> completedStepIds,
        List<String> runningStepIds,
        List<String> failedStepIds,
        List<String> blockedStepIds,
        List<OrchestrationPlanStep> readyTaskSteps,
        List<OrchestrationPlanStep> readyGateSteps,
        boolean allCompleted,
        String recommendedAction) {
}
