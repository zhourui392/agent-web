package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.lane.LaneProvisioningPort;
import com.example.agentweb.app.orchestration.WorkflowArtifactStore;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.ClarificationQuestion;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.ClarifyVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.DesignReviewVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.DesignVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.ResearchVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictParser;
import com.example.agentweb.app.orchestration.workflow.WorkflowChildDispatcher.ParsedStageResult;
import com.example.agentweb.app.orchestration.workflow.WorkflowChildDispatcher.StageDispatchRequest;
import com.example.agentweb.app.orchestration.workflow.WorkflowFrontStageHandler.CoreDeps;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.WorkflowState;
import com.example.agentweb.domain.worktree.WorkspacePathPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests front-half workflow stages: delayed Lane allocation (T6), async clarification
 * pause/resume (T7), design review P1 rework loop (T9), small-feature exemption (T11),
 * and cross-task file footprint conflict warnings (T17).
 *
 * @author zhourui
 * @since 2026-12-20
 */
class WorkflowFrontStageHandlerTest {

    private static final Instant NOW = Instant.parse("2026-12-20T04:00:00Z");

    @TempDir
    Path tempDir;

    @Test
    void clarifiesAndParksWithZeroLaneAllocationThenResumesToResearch() {
        WorkflowChildDispatcher dispatcher = mock(WorkflowChildDispatcher.class);
        OrchestrationPlanRepository planRepo = mock(OrchestrationPlanRepository.class);
        WorkflowEventPublisher events = mock(WorkflowEventPublisher.class);
        LaneProvisioningPort lanePort = mock(LaneProvisioningPort.class);
        WorkflowFrontStageHandler handler = handler(dispatcher, planRepo, events, lanePort);

        OrchestrationPlan plan = newPlan("p-t7", HitlPolicy.TIERED, false);
        plan.transitionTo(WorkflowState.CLARIFYING, "start", NOW);

        ClarifyVerdict ambiguous = new ClarifyVerdict(true, List.of("AC1"), List.of("api"),
                List.of(new ClarificationQuestion("q1", "Default merge?", List.of("KEEP", "MERGE"), true)));
        when(dispatcher.runVerdictStage(any(), any()))
                .thenReturn(new ParsedStageResult<>("d1", "{}", ambiguous));

        handler.handleClarifying(plan);

        assertEquals(WorkflowState.WAITING_CLARIFICATION, plan.getWorkflowState());
        assertNull(plan.getLaneId());
        verify(lanePort, never()).allocateLane(any());
        verify(events).publish(eq("p-t7"), eq(WorkflowEventPublisher.EVT_CLARIFICATION_REQUESTED),
                eq("WAITING_CLARIFICATION"), any());

        // User answers -> resume CLARIFYING -> clear -> RESEARCHING
        plan.submitClarification("{\"answers\":[{\"questionId\":\"q1\",\"selectedOption\":\"KEEP\"}]}", NOW);
        ClarifyVerdict clear = new ClarifyVerdict(false, List.of("AC1"), List.of("api"), List.of());
        when(dispatcher.runVerdictStage(any(), any()))
                .thenReturn(new ParsedStageResult<>("d2", "{}", clear));

        handler.handleClarifying(plan);

        assertEquals(WorkflowState.RESEARCHING, plan.getWorkflowState());
        verify(lanePort, never()).allocateLane(any());
    }

    @Test
    void runsDesignReviewReworkLoopAndEmitsConflictWarningsWithoutAllocatingLane() {
        WorkflowChildDispatcher dispatcher = mock(WorkflowChildDispatcher.class);
        OrchestrationPlanRepository planRepo = mock(OrchestrationPlanRepository.class);
        WorkflowEventPublisher events = mock(WorkflowEventPublisher.class);
        LaneProvisioningPort lanePort = mock(LaneProvisioningPort.class);
        WorkflowFrontStageHandler handler = handler(dispatcher, planRepo, events, lanePort);

        OrchestrationPlan plan = newPlan("p-t9", HitlPolicy.TIERED, false);
        plan.transitionTo(WorkflowState.CLARIFYING, "s", NOW);
        plan.transitionTo(WorkflowState.RESEARCHING, "s", NOW);

        ResearchVerdict needsDesign = new ResearchVerdict(
                List.of("fact"), List.of("svc-a", "svc-b"), List.of(), false, true, "", List.of("src/core/"));
        DesignVerdict designDoc = new DesignVerdict(
                "Add lanes", "DDD", List.of("POST /api"), List.of("src/core/Foo.java"), List.of(), "# Design v1");
        DesignReviewVerdict reject = new DesignReviewVerdict(false, List.of("missing rollback"), List.of(), "Rework");
        DesignReviewVerdict pass = new DesignReviewVerdict(true, List.of(), List.of(), "LGTM");
        when(lanePort.detectFileFootprintConflicts(eq("p-t9"), any(), any()))
                .thenReturn(List.of("Overlap with lane-2 on src/core/Foo.java"));

        when(dispatcher.runVerdictStage(any(), any()))
                .thenReturn(new ParsedStageResult<>("d1", "{}", needsDesign))
                .thenReturn(new ParsedStageResult<>("d2", "{}", designDoc))
                .thenReturn(new ParsedStageResult<>("d3", "{}", reject))
                .thenReturn(new ParsedStageResult<>("d4", "{}", designDoc))
                .thenReturn(new ParsedStageResult<>("d5", "{}", pass));

        handler.handleResearching(plan);
        assertEquals(WorkflowState.DESIGNING, plan.getWorkflowState());

        handler.handleDesigning(plan);
        assertEquals(WorkflowState.DESIGN_VERIFYING, plan.getWorkflowState());

        handler.handleDesignVerifying(plan, null, Map.of("other-plan", List.of("src/core/Foo.java")));
        assertEquals(WorkflowState.DESIGNING, plan.getWorkflowState());
        assertEquals(1, plan.getRetryCounts().logicRetriesFor("DESIGN_VERIFYING"));

        handler.handleDesigning(plan);
        handler.handleDesignVerifying(plan, null, Map.of("other-plan", List.of("src/core/Foo.java")));
        assertEquals(WorkflowState.WAITING_DESIGN_APPROVAL, plan.getWorkflowState());
        assertEquals(List.of("Overlap with lane-2 on src/core/Foo.java"), plan.getConflictWarnings());
        verify(lanePort, never()).allocateLane(any());
        verify(events).publish(eq("p-t9"), eq(WorkflowEventPublisher.EVT_DESIGN_READY),
                eq("WAITING_DESIGN_APPROVAL"), any());
    }

    @Test
    void shortCircuitsDesignWhenExemptAndHonorsForceDesignOverride() {
        WorkflowChildDispatcher dispatcher = mock(WorkflowChildDispatcher.class);
        OrchestrationPlanRepository planRepo = mock(OrchestrationPlanRepository.class);
        WorkflowEventPublisher events = mock(WorkflowEventPublisher.class);
        WorkflowFrontStageHandler handler = handler(dispatcher, planRepo, events, null);

        ResearchVerdict exempt = new ResearchVerdict(
                List.of("small"), List.of("svc-a"), List.of(), true, false, "single-repo typo", List.of("a.java"));
        when(dispatcher.runVerdictStage(any(), any()))
                .thenReturn(new ParsedStageResult<>("d1", "{}", exempt));

        OrchestrationPlan smallPlan = newPlan("p-t11", HitlPolicy.TIERED, false);
        smallPlan.transitionTo(WorkflowState.CLARIFYING, "s", NOW);
        smallPlan.transitionTo(WorkflowState.RESEARCHING, "s", NOW);
        handler.handleResearching(smallPlan);
        assertFalse(smallPlan.isDesignRequired());
        assertEquals(WorkflowState.SPLITTING_TASKS, smallPlan.getWorkflowState());

        OrchestrationPlan forcedPlan = newPlan("p-force", HitlPolicy.TIERED, true);
        forcedPlan.transitionTo(WorkflowState.CLARIFYING, "s", NOW);
        forcedPlan.transitionTo(WorkflowState.RESEARCHING, "s", NOW);
        handler.handleResearching(forcedPlan);
        assertTrue(forcedPlan.isDesignRequired());
        assertEquals(WorkflowState.DESIGNING, forcedPlan.getWorkflowState());
    }

    @Test
    void fallsBackToPathPolicyDefaultRootWhenPlanWorkspaceRootIsNull() {
        WorkflowChildDispatcher dispatcher = mock(WorkflowChildDispatcher.class);
        OrchestrationPlanRepository planRepo = mock(OrchestrationPlanRepository.class);
        WorkflowEventPublisher events = mock(WorkflowEventPublisher.class);
        WorkspacePathPolicy pathPolicy = mock(WorkspacePathPolicy.class);
        when(pathPolicy.defaultWorkspaceRoot()).thenReturn(Optional.of("/ws/default-root"));

        WorkflowFrontStageHandler handler = handler(dispatcher, planRepo, events, null);
        handler.setPathPolicy(pathPolicy);

        OrchestrationPlan plan = OrchestrationPlan.createStateMachine(OrchestrationPlan.PlanState.builder()
                .id("p-ws-null").ownerUserId("u1").title("Legacy null root").requirementText("req")
                .workspaceRoot(null).targetServices(List.of())
                .hitlPolicy(HitlPolicy.TIERED).designRequired(false).createdAt(NOW).build());
        plan.transitionTo(WorkflowState.CLARIFYING, "s", NOW);

        ClarifyVerdict clear = new ClarifyVerdict(false, List.of(), List.of(), List.of());
        when(dispatcher.runVerdictStage(any(), any()))
                .thenReturn(new ParsedStageResult<>("d1", "{}", clear));

        handler.handleClarifying(plan);

        ArgumentCaptor<StageDispatchRequest> captor = ArgumentCaptor.forClass(StageDispatchRequest.class);
        verify(dispatcher).runVerdictStage(captor.capture(), any());
        assertEquals("/ws/default-root", captor.getValue().workingDir());
    }

    private WorkflowFrontStageHandler handler(WorkflowChildDispatcher dispatcher,
                                              OrchestrationPlanRepository planRepo,
                                              WorkflowEventPublisher events,
                                              LaneProvisioningPort lanePort) {
        CoreDeps deps = new CoreDeps(dispatcher, new WorkflowVerdictParser(),
                new WorkflowArtifactStore(tempDir.toString()), planRepo);
        return new WorkflowFrontStageHandler(deps, events, lanePort, null, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private OrchestrationPlan newPlan(String id, HitlPolicy policy, boolean forceDesign) {
        return OrchestrationPlan.createStateMachine(OrchestrationPlan.PlanState.builder()
                .id(id).ownerUserId("u1").title("Task " + id).requirementText("req")
                .workspaceRoot(tempDir.toString()).targetServices(List.of("svc-a"))
                .hitlPolicy(policy).designRequired(forceDesign).createdAt(NOW).build());
    }
}
