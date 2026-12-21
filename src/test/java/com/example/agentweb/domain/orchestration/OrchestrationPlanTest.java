package com.example.agentweb.domain.orchestration;

import com.example.agentweb.domain.mode.OrchestrationPolicy.PlanExecutionMode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests DAG topological staging, cycle rejection, and approval lifecycle on {@link OrchestrationPlan}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class OrchestrationPlanTest {

    private static final Instant T0 = Instant.parse("2026-12-20T01:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-20T01:01:00Z");
    private static final Instant T2 = Instant.parse("2026-12-20T01:02:00Z");
    private static final int STAGE_THREE = 3;

    @Test
    void computesParallelAndSerialStagesUsingKahnOrdering() {
        List<OrchestrationPlanStep> steps = List.of(
                step("a", "Step A", "writer", List.of()),
                step("b", "Step B", "writer", List.of()),
                step("c", "Step C", "tester", List.of("a", "b")),
                step("d", "Step D", "reviewer", List.of("c")));
        OrchestrationPlan plan = OrchestrationPlan.create(
                "run-1", "Summary", PlanExecutionMode.AUTO_EXECUTE, steps, T0);

        assertEquals(1, stageOf(plan, "a"));
        assertEquals(1, stageOf(plan, "b"));
        assertEquals(2, stageOf(plan, "c"));
        assertEquals(STAGE_THREE, stageOf(plan, "d"));
        assertEquals(PlanApprovalStatus.NOT_REQUIRED, plan.getApprovalStatus());
        assertTrue(plan.hasStep("c"));
        assertFalse(plan.hasStep("missing"));
        plan.requireExecutionAllowed();
    }

    @Test
    void rejectsEmptyDuplicatesSelfAndUnknownDependenciesAndCycles() {
        assertThrows(IllegalArgumentException.class, () -> OrchestrationPlan.create(
                "run-1", "s", PlanExecutionMode.AUTO_EXECUTE, List.of(), T0));
        assertThrows(IllegalArgumentException.class, () -> OrchestrationPlan.create(
                "run-1", "s", PlanExecutionMode.AUTO_EXECUTE,
                List.of(step("a", "A", "r", List.of()), step("a", "A2", "r", List.of())), T0));
        assertThrows(IllegalArgumentException.class, () -> OrchestrationPlan.create(
                "run-1", "s", PlanExecutionMode.AUTO_EXECUTE,
                List.of(step("a", "A", "r", List.of("a"))), T0));
        assertThrows(IllegalArgumentException.class, () -> OrchestrationPlan.create(
                "run-1", "s", PlanExecutionMode.AUTO_EXECUTE,
                List.of(step("a", "A", "r", List.of("unknown"))), T0));
        assertThrows(IllegalArgumentException.class, () -> OrchestrationPlan.create(
                "run-1", "s", PlanExecutionMode.AUTO_EXECUTE,
                List.of(step("a", "A", "r", List.of("b")), step("b", "B", "r", List.of("a"))), T0));
        assertThrows(IllegalArgumentException.class, () -> OrchestrationPlan.create(
                "run-1", "s", PlanExecutionMode.AUTO_EXECUTE,
                List.of(
                        step("a", "A", "r", List.of("c")),
                        step("b", "B", "r", List.of("a")),
                        step("c", "C", "r", List.of("b"))), T0));
    }

    @Test
    void enforcesConfirmBeforeRunApprovalAndResetsOnRevision() {
        OrchestrationPlan plan = OrchestrationPlan.create(
                "run-2", "v1", PlanExecutionMode.CONFIRM_BEFORE_RUN,
                List.of(step("s1", "One", "coder", List.of())), T0);

        assertEquals(PlanApprovalStatus.PENDING_APPROVAL, plan.getApprovalStatus());
        assertThrows(IllegalStateException.class, plan::requireExecutionAllowed);

        plan.approve("go", T1);
        assertEquals(PlanApprovalStatus.APPROVED, plan.getApprovalStatus());
        assertEquals("go", plan.getApprovalComment());
        plan.requireExecutionAllowed();
        assertThrows(IllegalStateException.class, () -> plan.reject("late", T2));

        plan.revise("v2", List.of(step("s1", "One", "coder", List.of())), T2);
        assertEquals(2, plan.getRevision());
        assertEquals(PlanApprovalStatus.PENDING_APPROVAL, plan.getApprovalStatus());
        assertNull(plan.getApprovalComment());
        assertNull(plan.getDecidedAt());
        assertThrows(IllegalStateException.class, plan::requireExecutionAllowed);

        plan.reject("split s1", T2);
        assertEquals(PlanApprovalStatus.REJECTED, plan.getApprovalStatus());
        assertEquals("split s1", plan.getApprovalComment());
    }

    private static OrchestrationPlanStep step(String id, String title, String role, List<String> deps) {
        return OrchestrationPlanStep.builder()
                .stepId(id)
                .title(title)
                .roleMention(role)
                .dependsOn(deps)
                .fileScope(List.of("src/"))
                .build();
    }

    private static int stageOf(OrchestrationPlan plan, String stepId) {
        return plan.getSteps().stream()
                .filter(s -> s.getStepId().equals(stepId))
                .findFirst()
                .orElseThrow()
                .getStageIndex();
    }
}
