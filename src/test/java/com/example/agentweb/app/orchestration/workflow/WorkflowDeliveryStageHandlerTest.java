package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.lane.LaneModels.SecondaryUnitWorktree;
import com.example.agentweb.app.lane.LaneModels.UnitMergeResult;
import com.example.agentweb.app.lane.LaneProvisioningPort;
import com.example.agentweb.app.orchestration.WorkflowArtifactStore;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner.CommandExecutionResult;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner.CommandTier;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.CodeReviewVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.SplitTasksVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.TaskUnitInput;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.VerifierVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictParser;
import com.example.agentweb.app.orchestration.workflow.WorkflowChildDispatcher.ChildRunResult;
import com.example.agentweb.app.orchestration.workflow.WorkflowChildDispatcher.ParsedStageResult;
import com.example.agentweb.app.orchestration.workflow.WorkflowDeliveryStageHandler.CoreDeps;
import com.example.agentweb.app.orchestration.workflow.WorkflowDeliveryStageHandler.LaneDeps;
import com.example.agentweb.domain.lane.LaneRepoWorktree;
import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.lane.LaneServiceProfileRepository;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.domain.lane.LaneWorkspaceRepository;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.TaskUnit;
import com.example.agentweb.domain.orchestration.WorkflowState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests delivery workflow stages: task splitting &amp; lane provisioning (T11/T13),
 * secondary unit worktree review + Lane-only merge (T14), scope violation block (T14-err),
 * and tiered verification with bounded auto-fix and independent verifier (T15).
 *
 * @author zhourui
 * @since 2026-12-20
 */
class WorkflowDeliveryStageHandlerTest {

    private static final Instant NOW = Instant.parse("2026-12-20T05:00:00Z");

    @TempDir
    Path tempDir;

    @Test
    void executesUnitInSecondaryWorktreeMergesToLaneAndCleansUp() {
        Fixtures f = createFixtures();
        OrchestrationPlan plan = planWithUnit("p-t14", WorkflowState.EXECUTING_UNITS);
        LaneWorkspace ws = activeLane("lane-1", "p-t14");
        SecondaryUnitWorktree wt = new SecondaryUnitWorktree(
                "lane-1", "svc-a", "u1", 1, "wt-unit/u1", "base1", tempDir.toString());

        when(f.laneRepo.findActiveByPlanId("p-t14")).thenReturn(Optional.of(ws));
        when(f.lanePort.allocateUnitWorktree(any())).thenReturn(wt);
        when(f.dispatcher.runWithEnvRetry(any()))
                .thenReturn(new ChildRunResult("d-code", true, "diff ok", List.of(), null, null));
        when(f.dispatcher.runVerdictStage(any(), any()))
                .thenReturn(new ParsedStageResult<>("d-rev", "{}",
                        new CodeReviewVerdict(true, List.of(), List.of(), "clean")));
        when(f.lanePort.integrateUnitWorktree(any()))
                .thenReturn(new UnitMergeResult(true, false, "base1", "head2", List.of(), "ok"));

        f.handler.handleExecutingUnits(plan);

        assertEquals(WorkflowState.TESTING_VERIFYING, plan.getWorkflowState());
        verify(f.lanePort).integrateUnitWorktree(any());
        verify(f.lanePort).cleanupUnitWorktree(any());
        verify(f.lanePort, never()).mergeLaneToBase(any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void blocksMergeAndParksForInterventionOnScopeViolation() {
        Fixtures f = createFixtures();
        OrchestrationPlan plan = planWithUnit("p-t14-err", WorkflowState.EXECUTING_UNITS);
        LaneWorkspace ws = activeLane("lane-2", "p-t14-err");
        SecondaryUnitWorktree wt = new SecondaryUnitWorktree(
                "lane-2", "svc-a", "u1", 1, "wt-unit/u1", "base1", tempDir.toString());

        when(f.laneRepo.findActiveByPlanId("p-t14-err")).thenReturn(Optional.of(ws));
        when(f.lanePort.allocateUnitWorktree(any())).thenReturn(wt);
        when(f.dispatcher.runWithEnvRetry(any()))
                .thenReturn(new ChildRunResult("d-code", true, "edited secret", List.of("secrets/key.txt"), null, null));

        f.handler.handleExecutingUnits(plan);

        assertEquals(WorkflowState.NEEDS_INTERVENTION, plan.getWorkflowState());
        assertEquals("SCOPE_VIOLATION", plan.getLastErrorCode());
        verify(f.lanePort, never()).integrateUnitWorktree(any());
        verify(f.lanePort, never()).cleanupUnitWorktree(any());
    }

    @Test
    void triggersAutoFixOnL0FailureThenAdvancesToReportingAfterVerifierPasses() throws Exception {
        Fixtures f = createFixtures();
        OrchestrationPlan plan = planWithUnit("p-t15", WorkflowState.TESTING_VERIFYING);
        LaneWorkspace ws = activeLane("lane-3", "p-t15");
        LaneServiceProfile profile = LaneServiceProfile.builder()
                .serviceId("svc-a").displayName("Service A").kind("java")
                .repoPath(tempDir.toString()).baseBranch("main").portBase(9000)
                .l0Checks(List.of("mvn test")).enabled(true).createdAt(NOW).updatedAt(NOW).build();

        when(f.laneRepo.findActiveByPlanId("p-t15")).thenReturn(Optional.of(ws));
        when(f.profileRepo.findByIds(List.of("svc-a"))).thenReturn(List.of(profile));
        when(f.lanePort.renderShellEnv(ws, "svc-a")).thenReturn(Map.of("VIBE_TAG", "vv-test"));
        when(f.cmdRunner.execute(any()))
                .thenReturn(new CommandExecutionResult("mvn test", CommandTier.L0, 1, false, "FAIL", 50L))
                .thenReturn(new CommandExecutionResult("mvn test", CommandTier.L0, 0, false, "OK", 50L));
        when(f.dispatcher.runVerdictStage(any(), any()))
                .thenReturn(new ParsedStageResult<>("d-ver", "{}",
                        new VerifierVerdict(true, Map.of("E1", "mvn test exit 0"), List.of(), "All green")));

        f.handler.handleTestingVerifying(plan);
        assertEquals(WorkflowState.EXECUTING_UNITS, plan.getWorkflowState());
        assertEquals(1, plan.getRetryCounts().logicRetriesFor("TESTING_VERIFYING"));

        plan.transitionTo(WorkflowState.TESTING_VERIFYING, "fixed", NOW);
        f.handler.handleTestingVerifying(plan);
        assertEquals(WorkflowState.REPORTING, plan.getWorkflowState());
        assertEquals(1, plan.getArtifacts().size());
    }

    @Test
    void cleansUpRejectedUnitWorktreeBeforeReworkAttempt() {
        Fixtures f = createFixtures();
        OrchestrationPlan plan = planWithUnit("p-p1-clean", WorkflowState.EXECUTING_UNITS);
        LaneWorkspace ws = activeLane("lane-p1", "p-p1-clean");
        SecondaryUnitWorktree wt1 = new SecondaryUnitWorktree(
                "lane-p1", "svc-a", "u1", 1, "wt-unit/u1-1", "base1", tempDir.toString());
        SecondaryUnitWorktree wt2 = new SecondaryUnitWorktree(
                "lane-p1", "svc-a", "u1", 2, "wt-unit/u1-2", "base1", tempDir.toString());

        when(f.laneRepo.findActiveByPlanId("p-p1-clean")).thenReturn(Optional.of(ws));
        when(f.lanePort.allocateUnitWorktree(any())).thenReturn(wt1).thenReturn(wt2);
        when(f.dispatcher.runWithEnvRetry(any()))
                .thenReturn(new ChildRunResult("d-c1", true, "v1", List.of(), null, null))
                .thenReturn(new ChildRunResult("d-c2", true, "v2", List.of(), null, null));
        when(f.dispatcher.runVerdictStage(any(), any()))
                .thenReturn(new ParsedStageResult<>("d-r1", "{}",
                        new CodeReviewVerdict(false, List.of("fix bug"), List.of(), "reject")))
                .thenReturn(new ParsedStageResult<>("d-r2", "{}",
                        new CodeReviewVerdict(true, List.of(), List.of(), "ok")));
        when(f.lanePort.integrateUnitWorktree(any()))
                .thenReturn(new UnitMergeResult(true, false, "base1", "head2", List.of(), "ok"));

        f.handler.handleExecutingUnits(plan);

        assertEquals(WorkflowState.TESTING_VERIFYING, plan.getWorkflowState());
        verify(f.lanePort, org.mockito.Mockito.times(2)).cleanupUnitWorktree(any());
    }

    @Test
    void splitsValidUnitsAndProvisionsLane() {
        Fixtures f = createFixtures();
        OrchestrationPlan plan = OrchestrationPlan.createStateMachine(OrchestrationPlan.PlanState.builder()
                .id("p-t11").ownerUserId("u1").title("Small feat").requirementText("req")
                .workspaceRoot(tempDir.toString()).targetServices(List.of("svc-a"))
                .hitlPolicy(HitlPolicy.TIERED).createdAt(NOW).build());
        plan.transitionTo(WorkflowState.CLARIFYING, "s", NOW);
        plan.transitionTo(WorkflowState.RESEARCHING, "s", NOW);
        plan.recordResearchDecision(false, NOW);

        SplitTasksVerdict split = new SplitTasksVerdict(List.of(
                new TaskUnitInput("u1", "Do work", "d", "aiflow-coder-codex",
                        List.of(), List.of("svc-a"), List.of("src/a/"), List.of(), List.of())));
        when(f.dispatcher.runVerdictStage(any(), any()))
                .thenReturn(new ParsedStageResult<>("d-split", "{}", split));
        when(f.lanePort.allocateLane(any())).thenReturn(activeLane("lane-11", "p-t11"));

        f.handler.handleSplittingTasks(plan);
        assertEquals(WorkflowState.PROVISIONING_LANE, plan.getWorkflowState());

        f.handler.handleProvisioningLane(plan);
        assertEquals(WorkflowState.EXECUTING_UNITS, plan.getWorkflowState());
        assertEquals("lane-11", plan.getLaneId());
    }

    private Fixtures createFixtures() {
        WorkflowChildDispatcher dispatcher = mock(WorkflowChildDispatcher.class);
        OrchestrationPlanRepository planRepo = mock(OrchestrationPlanRepository.class);
        WorkflowEventPublisher events = mock(WorkflowEventPublisher.class);
        LaneProvisioningPort lanePort = mock(LaneProvisioningPort.class);
        LaneWorkspaceRepository laneRepo = mock(LaneWorkspaceRepository.class);
        LaneServiceProfileRepository profileRepo = mock(LaneServiceProfileRepository.class);
        WorkflowCommandRunner cmdRunner = mock(WorkflowCommandRunner.class);
        CoreDeps core = new CoreDeps(dispatcher, new WorkflowVerdictParser(),
                new WorkflowArtifactStore(tempDir.toString()), planRepo, events);
        LaneDeps lane = new LaneDeps(lanePort, laneRepo, profileRepo, cmdRunner);
        WorkflowDeliveryStageHandler handler = new WorkflowDeliveryStageHandler(
                core, lane, Clock.fixed(NOW, ZoneOffset.UTC));
        return new Fixtures(handler, dispatcher, planRepo, events, lanePort, laneRepo, profileRepo, cmdRunner);
    }

    private OrchestrationPlan planWithUnit(String id, WorkflowState target) {
        OrchestrationPlan plan = OrchestrationPlan.createStateMachine(OrchestrationPlan.PlanState.builder()
                .id(id).ownerUserId("u1").title("Task " + id).requirementText("req")
                .workspaceRoot(tempDir.toString()).targetServices(List.of("svc-a"))
                .hitlPolicy(HitlPolicy.TIERED).createdAt(NOW).build());
        plan.transitionTo(WorkflowState.CLARIFYING, "s", NOW);
        plan.transitionTo(WorkflowState.RESEARCHING, "s", NOW);
        plan.recordResearchDecision(false, NOW);
        plan.replaceTaskUnits(List.of(TaskUnit.builder()
                .unitId("u1").title("Unit 1").repos(List.of("svc-a"))
                .fileScope(List.of("src/a/")).stageIndex(1).build().toPlanStep()), NOW);
        plan.transitionTo(WorkflowState.PROVISIONING_LANE, "s", NOW);
        plan.bindLane("lane-x", NOW);
        plan.transitionTo(WorkflowState.EXECUTING_UNITS, "s", NOW);
        if (target == WorkflowState.TESTING_VERIFYING) {
            plan.transitionTo(WorkflowState.TESTING_VERIFYING, "s", NOW);
        }
        return plan;
    }

    private LaneWorkspace activeLane(String laneId, String planId) {
        LaneWorkspace lane = LaneWorkspace.reserve(
                new LaneWorkspace.ReserveSpec(laneId, planId, "u1", "demo", 1, Map.of("svc-a", 9010)), NOW);
        LaneRepoWorktree repo = LaneRepoWorktree.builder()
                .id("rw-1").laneId(laneId).serviceId("svc-a").repoPath(tempDir.toString())
                .baseRef("main").baseCommit("abc").branchName("feature/demo")
                .worktreePath(tempDir.toString()).allocatedPort(9010).createdAt(NOW).build();
        lane.activate(List.of(repo), Map.of("svc-a", 9010), NOW);
        return lane;
    }

    private record Fixtures(
            WorkflowDeliveryStageHandler handler,
            WorkflowChildDispatcher dispatcher,
            OrchestrationPlanRepository planRepo,
            WorkflowEventPublisher events,
            LaneProvisioningPort lanePort,
            LaneWorkspaceRepository laneRepo,
            LaneServiceProfileRepository profileRepo,
            WorkflowCommandRunner cmdRunner) {
    }
}
