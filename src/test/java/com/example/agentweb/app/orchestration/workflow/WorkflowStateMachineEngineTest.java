package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.orchestration.workflow.WorkflowChildDispatcher.StageExecutionException;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.TaskUnit;
import com.example.agentweb.domain.orchestration.WorkflowState;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies {@link WorkflowStateMachineEngine} parks unexpected stage failures in
 * {@link WorkflowState#NEEDS_INTERVENTION} and passes active plan footprints during
 * {@code DESIGN_VERIFYING}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class WorkflowStateMachineEngineTest {

    private static final Instant NOW = Instant.parse("2026-12-20T06:00:00Z");

    @Test
    void parksPlanInNeedsInterventionWhenStageThrowsUnexpectedly() {
        OrchestrationPlanRepository planRepo = mock(OrchestrationPlanRepository.class);
        WorkflowFrontStageHandler front = mock(WorkflowFrontStageHandler.class);
        WorkflowDeliveryStageHandler delivery = mock(WorkflowDeliveryStageHandler.class);
        WorkflowEventPublisher events = mock(WorkflowEventPublisher.class);

        OrchestrationPlan plan = OrchestrationPlan.createStateMachine(OrchestrationPlan.PlanState.builder()
                .id("p-err").ownerUserId("u1").title("Fail").requirementText("req")
                .hitlPolicy(HitlPolicy.TIERED).createdAt(NOW).build());
        plan.transitionTo(WorkflowState.CLARIFYING, "s", NOW);

        when(planRepo.findById("p-err")).thenReturn(Optional.of(plan));
        doThrow(new StageExecutionException("CLI_CRASH", "boom", false)).when(front).handleClarifying(plan);

        WorkflowStateMachineEngine engine = new WorkflowStateMachineEngine(
                planRepo, front, delivery, null, Clock.fixed(NOW, ZoneOffset.UTC));
        engine.setEventPublisher(events);
        engine.advanceUntilParked("p-err");

        assertEquals(WorkflowState.NEEDS_INTERVENTION, plan.getWorkflowState());
        assertEquals("CLI_CRASH", plan.getLastErrorCode());
        verify(planRepo).update(plan);
        verify(events).publish(eq("p-err"), eq(WorkflowEventPublisher.EVT_STATE_CHANGED),
                eq("NEEDS_INTERVENTION"), any());
    }

    @Test
    void passesActivePlanFootprintsIntoDesignVerifying() {
        OrchestrationPlanRepository planRepo = mock(OrchestrationPlanRepository.class);
        WorkflowFrontStageHandler front = mock(WorkflowFrontStageHandler.class);
        WorkflowDeliveryStageHandler delivery = mock(WorkflowDeliveryStageHandler.class);

        OrchestrationPlan current = OrchestrationPlan.createStateMachine(OrchestrationPlan.PlanState.builder()
                .id("p-cur").ownerUserId("u1").title("Cur").requirementText("req")
                .hitlPolicy(HitlPolicy.TIERED).createdAt(NOW).build());
        current.transitionTo(WorkflowState.CLARIFYING, "s", NOW);
        current.transitionTo(WorkflowState.RESEARCHING, "s", NOW);
        current.recordResearchDecision(true, NOW);
        current.transitionTo(WorkflowState.DESIGN_VERIFYING, "s", NOW);

        OrchestrationPlan other = OrchestrationPlan.createStateMachine(OrchestrationPlan.PlanState.builder()
                .id("p-other").ownerUserId("u2").title("Other").requirementText("req")
                .hitlPolicy(HitlPolicy.TIERED).createdAt(NOW).build());
        other.replaceTaskUnits(List.of(TaskUnit.builder()
                .unitId("u1").title("Touch core").fileScope(List.of("src/core/Foo.java"))
                .stageIndex(1).build().toPlanStep()), NOW);

        when(planRepo.findById("p-cur")).thenReturn(Optional.of(current)).thenReturn(Optional.empty());
        when(planRepo.findNonTerminalStateMachinePlans()).thenReturn(List.of(current, other));

        WorkflowStateMachineEngine engine = new WorkflowStateMachineEngine(
                planRepo, front, delivery, null, Clock.fixed(NOW, ZoneOffset.UTC));
        engine.advanceUntilParked("p-cur");

        verify(front).handleDesignVerifying(eq(current), eq(null),
                eq(Map.of("p-other", List.of("src/core/Foo.java"))));
    }
}
