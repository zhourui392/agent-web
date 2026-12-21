package com.example.agentweb.domain.orchestration;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Package-private helper managing step-level {@code APPROVAL_GATE} checkpoints and
 * spawn eligibility checks on behalf of {@link OrchestrationPlan}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
final class OrchestrationPlanCheckpoints {

    private OrchestrationPlanCheckpoints() {
    }

    static Map<String, PlanStepCheckpoint> immutable(Map<String, PlanStepCheckpoint> raw) {
        return (raw == null || raw.isEmpty()) ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
    }

    static PlanStepCheckpoint requestApproval(OrchestrationPlan plan, String stepId,
                                              String summary, List<String> artifacts, Instant now) {
        OrchestrationPlanStep step = requireGateStep(plan, stepId);
        PlanStepCheckpoint existing = plan.getStepCheckpoints().get(step.getStepId());
        if (existing != null && existing.getStatus() == PlanStepCheckpointStatus.PENDING_APPROVAL) {
            return existing;
        }
        return PlanStepCheckpoint.pending(step.getStepId(), summary, artifacts, now);
    }

    static PlanStepCheckpoint requirePending(OrchestrationPlan plan, String stepId) {
        OrchestrationPlanStep step = requireGateStep(plan, stepId);
        PlanStepCheckpoint existing = plan.getStepCheckpoints().get(step.getStepId());
        if (existing == null || existing.getStatus() != PlanStepCheckpointStatus.PENDING_APPROVAL) {
            throw new IllegalStateException("Step checkpoint is not waiting for approval: " + step.getStepId());
        }
        return existing;
    }

    static void requireEligibleForSpawn(OrchestrationPlan plan, String stepId, Set<String> succeededStepIds) {
        OrchestrationPlanStep step = requireStep(plan, stepId);
        if (step.isApprovalGate()) {
            throw new OrchestrationPlan.StepEligibilityException("PLAN_GATE_STEP_NOT_SPAWNABLE",
                    "Step '" + step.getStepId() + "' is an APPROVAL_GATE; call request_step_approval instead");
        }
        Set<String> completed = succeededStepIds == null ? Collections.emptySet() : succeededStepIds;
        for (String depId : step.getDependsOn()) {
            OrchestrationPlanStep dep = requireStep(plan, depId);
            if (dep.isApprovalGate()) {
                requireGateApproved(plan.getStepCheckpoints(), depId);
            } else if (!completed.contains(depId)) {
                throw new OrchestrationPlan.StepEligibilityException("PLAN_DEPENDENCY_UNSATISFIED",
                        "Step '" + step.getStepId() + "' depends on unfinished step '" + depId + "'");
            }
        }
    }

    static Map<String, PlanStepCheckpoint> put(Map<String, PlanStepCheckpoint> current,
                                               PlanStepCheckpoint updated) {
        Map<String, PlanStepCheckpoint> next = new LinkedHashMap<>(current);
        next.put(updated.getStepId(), updated);
        return Collections.unmodifiableMap(next);
    }

    private static void requireGateApproved(Map<String, PlanStepCheckpoint> checkpoints, String gateStepId) {
        PlanStepCheckpoint cp = checkpoints.get(gateStepId);
        if (cp == null || cp.getStatus() != PlanStepCheckpointStatus.APPROVED) {
            String status = cp == null ? PlanStepCheckpointStatus.NOT_REQUESTED.name() : cp.getStatus().name();
            throw new OrchestrationPlan.StepEligibilityException("STEP_APPROVAL_REQUIRED",
                    "Upstream APPROVAL_GATE '" + gateStepId + "' is not approved (status: " + status + ")");
        }
    }

    private static OrchestrationPlanStep requireStep(OrchestrationPlan plan, String stepId) {
        return plan.findStep(stepId).orElseThrow(() -> new OrchestrationPlan.StepEligibilityException(
                "PLAN_STEP_NOT_FOUND", "plan_step_id does not exist in the current orchestration plan: " + stepId));
    }

    private static OrchestrationPlanStep requireGateStep(OrchestrationPlan plan, String stepId) {
        OrchestrationPlanStep step = requireStep(plan, stepId);
        if (!step.isApprovalGate()) {
            throw new OrchestrationPlan.StepEligibilityException("INVALID_STEP_TYPE",
                    "Step '" + step.getStepId() + "' is not an APPROVAL_GATE step");
        }
        return step;
    }
}
