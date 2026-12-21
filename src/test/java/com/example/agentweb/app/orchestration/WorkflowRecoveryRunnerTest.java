package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.orchestration.WorkflowRecoveryRunner.RecoverySummary;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.AgentDelegationRepository;
import com.example.agentweb.domain.orchestration.DelegationStatus;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import com.example.agentweb.domain.orchestration.ExecutionEngineMode;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanEventRepository;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.PlanApprovalStatus;
import com.example.agentweb.domain.orchestration.WorkflowState;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies conservative startup recovery reconciliation (D-09, T18):
 * read-only phases interrupt orphans and re-dispatch; side-effect phases preserve
 * Lane/worktree metadata and park in {@link WorkflowState#NEEDS_INTERVENTION}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class WorkflowRecoveryRunnerTest {

    private static final Instant NOW = Instant.parse("2026-12-20T03:00:00Z");

    @Test
    void redispatchesReadOnlyPhasesAndParksSideEffectPhasesConservatively() {
        OrchestrationPlan readOnlyPlan = planAt("p-ro", WorkflowState.RESEARCHING, null);
        OrchestrationPlan sideEffectPlan = planAt("p-se", WorkflowState.EXECUTING_UNITS, "lane-9");
        OrchestrationPlan waitingPlan = planAt("p-wait", WorkflowState.WAITING_DESIGN_APPROVAL, null);

        AgentDelegation roOrphan = runningDelegation("del-ro", "p-ro", DelegationWorkspaceMode.READ_ONLY);
        AgentDelegation seOrphan = runningDelegation("del-se", "p-se", DelegationWorkspaceMode.ISOLATED_WRITE);

        OrchestrationPlanRepository planRepo = mock(OrchestrationPlanRepository.class);
        AgentDelegationRepository delRepo = mock(AgentDelegationRepository.class);
        OrchestrationPlanEventRepository eventRepo = mock(OrchestrationPlanEventRepository.class);

        when(planRepo.findNonTerminalStateMachinePlans())
                .thenReturn(List.of(readOnlyPlan, sideEffectPlan, waitingPlan));
        when(delRepo.findByPlanId("p-ro")).thenReturn(List.of(roOrphan));
        when(delRepo.findByPlanId("p-se")).thenReturn(List.of(seOrphan));

        WorkflowRecoveryRunner runner = new WorkflowRecoveryRunner(
                planRepo, delRepo, eventRepo, Clock.fixed(NOW, ZoneOffset.UTC));
        List<String> redispatchedIds = new ArrayList<>();
        RecoverySummary summary = runner.reconcile(plan -> redispatchedIds.add(plan.getId()));

        assertEquals(1, summary.redispatched());
        assertEquals(1, summary.movedToIntervention());
        assertEquals(2, summary.interruptedDelegations());
        assertEquals(1, summary.skippedHumanWait());
        assertEquals(List.of("p-ro"), redispatchedIds);

        assertEquals(DelegationStatus.INTERRUPTED, roOrphan.getStatus());
        assertEquals(DelegationStatus.INTERRUPTED, seOrphan.getStatus());
        assertEquals(WorkflowState.NEEDS_INTERVENTION, sideEffectPlan.getWorkflowState());
        assertEquals("lane-9", sideEffectPlan.getLaneId());
        assertEquals(WorkflowRecoveryRunner.CODE_RESTART_UNKNOWN, sideEffectPlan.getLastErrorCode());
        verify(planRepo).update(sideEffectPlan);
        verify(eventRepo).append(eq("p-se"), eq("workflow_state_changed"), any(), eq(NOW));
    }

    private static OrchestrationPlan planAt(String id, WorkflowState state, String laneId) {
        return OrchestrationPlan.restore(OrchestrationPlan.PlanState.builder()
                .id(id).ownerUserId("u1").executionEngine(ExecutionEngineMode.STATE_MACHINE)
                .workflowState(state).hitlPolicy(HitlPolicy.TIERED).laneId(laneId)
                .revision(1).approvalStatus(PlanApprovalStatus.NOT_REQUIRED)
                .steps(List.of()).createdAt(NOW).updatedAt(NOW).build());
    }

    private static AgentDelegation runningDelegation(String id, String planId, DelegationWorkspaceMode mode) {
        AgentDelegation del = AgentDelegation.create(AgentDelegation.DelegationState.builder()
                .id(id).planId(planId).agentId("agent-1").revision(1).sequenceNo(1)
                .taskPrompt("work").workspaceMode(mode).snapshotJson("{}").createdAt(NOW).build());
        del.markRunning("{\"handle\":\"h\"}", NOW);
        return del;
    }
}
