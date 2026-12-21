package com.example.agentweb.domain.orchestration;

import com.example.agentweb.domain.mode.OrchestrationPolicy;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests {@code APPROVAL_GATE} checkpoints and DAG dependency enforcement on {@link OrchestrationPlan}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class OrchestrationPlanCheckpointTest {

    private static final Instant NOW = Instant.parse("2026-12-20T02:00:00Z");

    @Test
    void enforcesTaskDependenciesAndGateApprovalLifecycle() {
        OrchestrationPlan plan = OrchestrationPlan.create(
                "run-gate", "feature flow",
                OrchestrationPolicy.PlanExecutionMode.AUTO_EXECUTE,
                List.of(
                        OrchestrationPlanStep.builder()
                                .stepId("scout").title("Scout").roleMention("aiflow-scout").build(),
                        OrchestrationPlanStep.builder()
                                .stepId("gate-impl").title("Confirm impl")
                                .stepType(PlanStepType.APPROVAL_GATE)
                                .dependsOn(List.of("scout")).build(),
                        OrchestrationPlanStep.builder()
                                .stepId("code").title("Implement").roleMention("aiflow-coder-codex")
                                .dependsOn(List.of("gate-impl"))
                                .fileScope(List.of("src/"))
                                .deniedPaths(List.of("config/locked.json")).build()),
                NOW);

        assertEquals(3, plan.findStep("code").orElseThrow().getStageIndex());
        assertEquals(OrchestrationPlanStep.GATE_ROLE_MENTION,
                plan.findStep("gate-impl").orElseThrow().getRoleMention());

        OrchestrationPlan.StepEligibilityException gateSpawnEx = assertThrows(
                OrchestrationPlan.StepEligibilityException.class,
                () -> plan.requireStepEligibleForSpawn("gate-impl", Set.of("scout")));
        assertEquals("PLAN_GATE_STEP_NOT_SPAWNABLE", gateSpawnEx.getErrorCode());

        OrchestrationPlan.StepEligibilityException unapprovedEx = assertThrows(
                OrchestrationPlan.StepEligibilityException.class,
                () -> plan.requireStepEligibleForSpawn("code", Set.of("scout")));
        assertEquals("STEP_APPROVAL_REQUIRED", unapprovedEx.getErrorCode());

        PlanStepCheckpoint pending = plan.requestStepApproval(
                "gate-impl", "Ready to implement", List.of("docs/design.md"), NOW);
        assertEquals(PlanStepCheckpointStatus.PENDING_APPROVAL, pending.getStatus());

        PlanStepCheckpoint approved = plan.approveStep("gate-impl", "go ahead", NOW.plusSeconds(5));
        assertEquals(PlanStepCheckpointStatus.APPROVED, approved.getStatus());
        plan.requireStepEligibleForSpawn("code", Set.of("scout"));

        OrchestrationPlan linearPlan = OrchestrationPlan.create(
                "run-lin", "linear",
                OrchestrationPolicy.PlanExecutionMode.AUTO_EXECUTE,
                List.of(
                        OrchestrationPlanStep.builder().stepId("a").title("A").roleMention("r1").build(),
                        OrchestrationPlanStep.builder().stepId("b").title("B").roleMention("r2")
                                .dependsOn(List.of("a")).build()),
                NOW);
        OrchestrationPlan.StepEligibilityException depEx = assertThrows(
                OrchestrationPlan.StepEligibilityException.class,
                () -> linearPlan.requireStepEligibleForSpawn("b", Set.of()));
        assertEquals("PLAN_DEPENDENCY_UNSATISFIED", depEx.getErrorCode());
        assertTrue(plan.findStep("code").orElseThrow().getDeniedPaths().contains("config/locked.json"));
    }
}
