package com.example.agentweb.domain.orchestration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure domain DAG calculator computing deterministic {@link PlanAdvancementState}
 * snapshots from an {@link OrchestrationPlan} and latest delegation statuses.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public final class OrchestrationPlanAdvancementCalculator {

    private OrchestrationPlanAdvancementCalculator() {
    }

    /**
     * Computes completed, active, failed, blocked, and next-ready steps for a plan.
     *
     * @param plan               orchestration plan aggregate
     * @param latestStepStatuses map of {@code stepId -> latest DelegationStatus}
     * @return immutable advancement snapshot
     */
    public static PlanAdvancementState compute(OrchestrationPlan plan,
                                               Map<String, DelegationStatus> latestStepStatuses) {
        Map<String, DelegationStatus> safeStatuses =
                latestStepStatuses == null ? Collections.emptyMap() : latestStepStatuses;
        Bucket bucket = new Bucket();
        classifyKnownStates(plan, safeStatuses, bucket);
        classifyPendingSteps(plan, bucket);
        boolean allCompleted = bucket.completed.size() == plan.getSteps().size();
        String recommended = recommendAction(plan, bucket, allCompleted);
        return new PlanAdvancementState(
                plan.getRevision(),
                plan.getApprovalStatus().name(),
                List.copyOf(bucket.completed),
                List.copyOf(bucket.running),
                List.copyOf(bucket.failed),
                List.copyOf(bucket.blocked),
                List.copyOf(bucket.readyTasks),
                List.copyOf(bucket.readyGates),
                allCompleted,
                recommended);
    }

    private static void classifyKnownStates(OrchestrationPlan plan,
                                            Map<String, DelegationStatus> statuses,
                                            Bucket bucket) {
        for (OrchestrationPlanStep step : plan.getSteps()) {
            String stepId = step.getStepId();
            if (step.isApprovalGate()) {
                classifyGate(plan.getStepCheckpoints().get(stepId), stepId, bucket);
                continue;
            }
            classifyTask(statuses.get(stepId), stepId, bucket);
        }
    }

    private static void classifyGate(PlanStepCheckpoint cp, String stepId, Bucket bucket) {
        if (cp == null) {
            return;
        }
        if (cp.getStatus() == PlanStepCheckpointStatus.APPROVED) {
            bucket.completed.add(stepId);
        } else if (cp.getStatus() == PlanStepCheckpointStatus.PENDING_APPROVAL) {
            bucket.running.add(stepId);
        } else if (cp.getStatus() == PlanStepCheckpointStatus.REJECTED) {
            bucket.failed.add(stepId);
        }
    }

    private static void classifyTask(DelegationStatus status, String stepId, Bucket bucket) {
        if (status == null) {
            return;
        }
        if (status == DelegationStatus.SUCCEEDED) {
            bucket.completed.add(stepId);
        } else if (status.isActive()) {
            bucket.running.add(stepId);
        } else {
            bucket.failed.add(stepId);
        }
    }

    private static void classifyPendingSteps(OrchestrationPlan plan, Bucket bucket) {
        for (OrchestrationPlanStep step : plan.getSteps()) {
            String stepId = step.getStepId();
            if (isAlreadyClassified(stepId, bucket)) {
                continue;
            }
            if (dependenciesMet(step, bucket.completed)) {
                if (step.isApprovalGate()) {
                    bucket.readyGates.add(step);
                } else {
                    bucket.readyTasks.add(step);
                }
            } else {
                bucket.blocked.add(stepId);
            }
        }
    }

    private static boolean isAlreadyClassified(String stepId, Bucket bucket) {
        return bucket.completed.contains(stepId)
                || bucket.running.contains(stepId)
                || bucket.failed.contains(stepId);
    }

    private static boolean dependenciesMet(OrchestrationPlanStep step, Set<String> completed) {
        for (String dep : step.getDependsOn()) {
            if (!completed.contains(dep)) {
                return false;
            }
        }
        return true;
    }

    private static String recommendAction(OrchestrationPlan plan, Bucket bucket, boolean allCompleted) {
        if (plan.getApprovalStatus() == PlanApprovalStatus.PENDING_APPROVAL) {
            return "CALL_WAIT_PLAN_APPROVAL";
        }
        if (plan.getApprovalStatus() == PlanApprovalStatus.REJECTED) {
            return "REVISE_PLAN";
        }
        if (allCompleted) {
            return "PLAN_COMPLETE";
        }
        if (!bucket.failed.isEmpty()) {
            return "HANDLE_FAILED_STEPS";
        }
        if (!bucket.readyGates.isEmpty()) {
            return "CALL_REQUEST_STEP_APPROVAL";
        }
        if (!bucket.readyTasks.isEmpty()) {
            return "SPAWN_READY_STEPS";
        }
        return "WAIT_ACTIVE_STEPS";
    }

    /**
     * Temporary classification sets for one DAG evaluation pass.
     *
     * @since 2026-12-20
     */
    private static final class Bucket {
        private final Set<String> completed = new LinkedHashSet<>();
        private final List<String> running = new ArrayList<>();
        private final List<String> failed = new ArrayList<>();
        private final List<String> blocked = new ArrayList<>();
        private final List<OrchestrationPlanStep> readyTasks = new ArrayList<>();
        private final List<OrchestrationPlanStep> readyGates = new ArrayList<>();
    }
}
