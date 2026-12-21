package com.example.agentweb.domain.orchestration;

import com.example.agentweb.domain.mode.OrchestrationPolicy.PlanExecutionMode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure domain tests for {@link OrchestrationPlan} state-machine transitions,
 * dual-track retry counters, value objects, and {@code LEGACY_MCP} compatibility (T1).
 *
 * @author zhourui
 * @since 2026-12-20
 */
class OrchestrationPlanStateMachineTest {

    private static final Instant T0 = Instant.parse("2026-12-20T01:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-20T01:01:00Z");
    private static final Instant T2 = Instant.parse("2026-12-20T01:02:00Z");

    @Test
    void runsFullStateMachineHappyPathWithClarificationAndDesignRetry() {
        OrchestrationPlan plan = newStateMachinePlan("plan-1", "user-1", HitlPolicy.TIERED, false);
        assertEquals(ExecutionEngineMode.STATE_MACHINE, plan.getExecutionEngine());
        assertEquals(WorkflowState.CREATED, plan.getWorkflowState());
        assertNull(plan.getParentRunId());
        assertEquals(0L, plan.getVersion());

        plan.transitionTo(WorkflowState.CLARIFYING, "start", T1);
        plan.requestClarification("{\"questions\":[{\"id\":\"q1\"}]}", T1);
        assertEquals(WorkflowState.WAITING_CLARIFICATION, plan.getWorkflowState());

        plan.submitClarification("{\"answers\":[{\"questionId\":\"q1\",\"selectedOption\":\"A\"}]}", T1);
        assertEquals(WorkflowState.CLARIFYING, plan.getWorkflowState());

        plan.transitionTo(WorkflowState.RESEARCHING, "clear", T1);
        plan.recordResearchDecision(true, T1);
        assertTrue(plan.isDesignRequired());
        assertEquals(WorkflowState.DESIGNING, plan.getWorkflowState());

        StageArtifact design = new StageArtifact("DESIGNING", "DESIGN_DOC",
                "artifacts/design.md", "a".repeat(64), "Initial design", T1);
        plan.addArtifact(design, T1);
        assertEquals(1, plan.getArtifacts().size());

        plan.transitionTo(WorkflowState.DESIGN_VERIFYING, "artifact ready", T1);
        assertEquals(1, plan.recordRetryAttempt("DESIGN_VERIFYING", false));
        assertFalse(plan.hasExceededLogicRetryLimit("DESIGN_VERIFYING"));
        plan.transitionTo(WorkflowState.DESIGNING, "p1 rework", T1);
        plan.transitionTo(WorkflowState.DESIGN_VERIFYING, "round 2", T1);

        plan.updateConflictWarnings(List.of("src/core/Foo.java overlaps lane-2"), T1);
        assertEquals(1, plan.getConflictWarnings().size());
        plan.transitionTo(WorkflowState.WAITING_DESIGN_APPROVAL, "review passed", T1);
        plan.approveDesign("approved", T1);
        assertEquals(WorkflowState.SPLITTING_TASKS, plan.getWorkflowState());

        plan.replaceTaskUnits(List.of(unit("u1", List.of()).toPlanStep()), T1);
        plan.transitionTo(WorkflowState.PROVISIONING_LANE, "valid dag", T1);
        plan.bindLane("lane-1", T1);
        assertEquals("lane-1", plan.getLaneId());
        plan.transitionTo(WorkflowState.EXECUTING_UNITS, "lane active", T1);
        plan.transitionTo(WorkflowState.TESTING_VERIFYING, "units merged", T1);
        plan.transitionTo(WorkflowState.REPORTING, "checks green", T1);
        plan.transitionTo(WorkflowState.READY_FOR_REVIEW, "report ready", T2);
        plan.complete("KEEP_BRANCH", T2);
        assertEquals(WorkflowState.COMPLETED, plan.getWorkflowState());
        assertTrue(plan.getWorkflowState().isTerminal());
    }

    @Test
    void shortCircuitsDesignWhenExemptFromResearch() {
        OrchestrationPlan plan = newStateMachinePlan("plan-exempt", "user-1", HitlPolicy.TIERED, false);
        plan.transitionTo(WorkflowState.CLARIFYING, "start", T1);
        plan.transitionTo(WorkflowState.RESEARCHING, "no ambiguity", T1);
        plan.recordResearchDecision(false, T1);

        assertFalse(plan.isDesignRequired());
        assertEquals(WorkflowState.SPLITTING_TASKS, plan.getWorkflowState());
    }

    @Test
    void isolatesEnvRetriesFromLogicRetryLimitAndSupportsInterventionResume() {
        OrchestrationPlan plan = newStateMachinePlan("plan-retry", "user-1", HitlPolicy.TIERED, true);
        plan.transitionTo(WorkflowState.CLARIFYING, "start", T1);
        plan.transitionTo(WorkflowState.RESEARCHING, "ok", T1);
        plan.recordResearchDecision(true, T1);
        plan.transitionTo(WorkflowState.DESIGN_VERIFYING, "verify", T1);

        assertEquals(0, plan.recordRetryAttempt("DESIGN_VERIFYING", true));
        assertEquals(0, plan.recordRetryAttempt("DESIGN_VERIFYING", true));
        assertEquals(2, plan.getRetryCounts().envRetriesFor("DESIGN_VERIFYING"));
        assertFalse(plan.hasExceededLogicRetryLimit("DESIGN_VERIFYING"));

        assertEquals(1, plan.recordRetryAttempt("DESIGN_VERIFYING", false));
        assertEquals(2, plan.recordRetryAttempt("DESIGN_VERIFYING", false));
        assertFalse(plan.hasExceededLogicRetryLimit("DESIGN_VERIFYING"));
        assertEquals(3, plan.recordRetryAttempt("DESIGN_VERIFYING", false));
        assertTrue(plan.hasExceededLogicRetryLimit("DESIGN_VERIFYING"));

        plan.markNeedsIntervention("DESIGN_RETRY_EXCEEDED", "exceeded 2 rounds", T1);
        assertEquals(WorkflowState.NEEDS_INTERVENTION, plan.getWorkflowState());
        assertEquals("DESIGN_RETRY_EXCEEDED", plan.getLastErrorCode());

        assertThrows(IllegalArgumentException.class,
                () -> plan.resumeFromIntervention(WorkflowState.COMPLETED, "bad target", true, T2));

        plan.resumeFromIntervention(WorkflowState.DESIGNING, "simplify API", true, T2);
        assertEquals(WorkflowState.DESIGNING, plan.getWorkflowState());
        assertNull(plan.getLastErrorCode());
        assertEquals(0, plan.getRetryCounts().logicRetriesFor("DESIGNING"));
        assertEquals(0, plan.getRetryCounts().logicRetriesFor("DESIGN_VERIFYING"));
        assertEquals(0, plan.getRetryCounts().envRetriesFor("DESIGN_VERIFYING"));
        assertFalse(plan.hasExceededLogicRetryLimit("DESIGN_VERIFYING"));
    }

    @Test
    void rejectsIllegalStateTransitionsAndLegacyStateMachineCalls() {
        OrchestrationPlan plan = newStateMachinePlan("plan-bad", "user-1", HitlPolicy.TIERED, false);
        assertThrows(IllegalStateException.class,
                () -> plan.transitionTo(WorkflowState.COMPLETED, "skip", T1));
        assertThrows(IllegalStateException.class,
                () -> plan.approveDesign("premature", T1));
        assertThrows(IllegalStateException.class,
                () -> plan.submitClarification("{}", T1));
        assertThrows(IllegalStateException.class,
                () -> plan.complete("nope", T1));
        plan.cancel("user cancelled", T1);
        assertEquals(WorkflowState.CANCELLED, plan.getWorkflowState());
        assertThrows(IllegalStateException.class,
                () -> plan.transitionTo(WorkflowState.CLARIFYING, "reopen", T2));

        OrchestrationPlan legacy = OrchestrationPlan.create(
                "run-legacy", "Legacy plan", PlanExecutionMode.AUTO_EXECUTE,
                List.of(unit("s1", List.of()).toPlanStep()), T0);
        assertEquals("run-legacy", legacy.getId());
        assertEquals(ExecutionEngineMode.LEGACY_MCP, legacy.getExecutionEngine());
        assertNull(legacy.getWorkflowState());
        assertThrows(IllegalStateException.class,
                () -> legacy.transitionTo(WorkflowState.CLARIFYING, "invalid", T1));
    }

    @Test
    void supportsReworkAndDesignRejectionAndBuildsTaskUnitValueObject() {
        OrchestrationPlan plan = newStateMachinePlan("plan-rework", "user-1", HitlPolicy.CONSERVATIVE, false);
        plan.transitionTo(WorkflowState.CLARIFYING, "s", T1);
        plan.transitionTo(WorkflowState.RESEARCHING, "s", T1);
        plan.recordResearchDecision(true, T1);
        plan.transitionTo(WorkflowState.DESIGN_VERIFYING, "s", T1);
        plan.transitionTo(WorkflowState.WAITING_DESIGN_APPROVAL, "s", T1);
        plan.rejectDesign("missing rollback", T1);
        assertEquals(WorkflowState.DESIGNING, plan.getWorkflowState());
        assertEquals("missing rollback", plan.getApprovalComment());

        plan.transitionTo(WorkflowState.DESIGN_VERIFYING, "s", T1);
        plan.transitionTo(WorkflowState.WAITING_DESIGN_APPROVAL, "s", T1);
        plan.approveDesign("ok", T1);
        plan.transitionTo(WorkflowState.PROVISIONING_LANE, "s", T1);
        plan.transitionTo(WorkflowState.EXECUTING_UNITS, "s", T1);
        plan.transitionTo(WorkflowState.TESTING_VERIFYING, "s", T1);
        plan.transitionTo(WorkflowState.REPORTING, "s", T1);
        plan.transitionTo(WorkflowState.READY_FOR_REVIEW, "s", T1);
        plan.requestRework("fix edge case", T2);
        assertEquals(WorkflowState.EXECUTING_UNITS, plan.getWorkflowState());

        TaskUnit u = unit("u-api", List.of("u-domain"));
        assertEquals("u-api", u.getUnitId());
        assertEquals(List.of("service-a"), u.getRepos());
        assertEquals(List.of("mvn test"), u.getVerifyCommands());
        assertNotNull(u.toPlanStep());
        assertEquals(u.getUnitId(), u.toPlanStep().getStepId());
    }

    @Test
    void validatesWorkflowStateMetadataAndEnumeratesSeventeenStates() {
        assertEquals(17, WorkflowState.values().length);
        assertTrue(WorkflowState.CLARIFYING.isReadOnlyPhase());
        assertTrue(WorkflowState.EXECUTING_UNITS.isSideEffectPhase());
        assertTrue(WorkflowState.WAITING_DESIGN_APPROVAL.isWaitingForHuman());
        assertTrue(WorkflowState.FAILED.isTerminal());
    }

    private static OrchestrationPlan newStateMachinePlan(String id, String owner,
                                                         HitlPolicy policy, boolean designRequired) {
        return OrchestrationPlan.createStateMachine(OrchestrationPlan.PlanState.builder()
                .id(id)
                .ownerUserId(owner)
                .title("Parallel delivery " + id)
                .requirementText("Implement feature cleanly")
                .workspaceRoot("/workspace/app")
                .targetServices(List.of("service-a"))
                .hitlPolicy(policy)
                .designRequired(designRequired)
                .clientRequestId("req-" + id)
                .createdAt(T0)
                .build());
    }

    private static TaskUnit unit(String id, List<String> deps) {
        return TaskUnit.builder()
                .unitId(id)
                .title("Unit " + id)
                .roleMention("aiflow-coder")
                .dependsOn(deps)
                .repos(List.of("service-a"))
                .fileScope(List.of("src/main/java/"))
                .deniedPaths(List.of("src/main/resources/secrets/"))
                .verifyCommands(List.of("mvn test"))
                .stageIndex(1)
                .build();
    }
}
