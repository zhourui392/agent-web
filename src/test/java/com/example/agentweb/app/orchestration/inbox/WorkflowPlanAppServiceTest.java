package com.example.agentweb.app.orchestration.inbox;

import com.example.agentweb.app.lane.LaneModels.LaneMergeToBaseResult;
import com.example.agentweb.app.lane.LaneProvisioningPort;
import com.example.agentweb.app.lane.LaneQueryService;
import com.example.agentweb.app.orchestration.WorkflowArtifactStore;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.ClarificationAnswer;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowBucketCounts;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCancelRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowClarifyRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCompleteRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCompleteResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCreateRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowDesignDecisionRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowResumeRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService.CancelOutcome;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService.CreateOutcome;
import com.example.agentweb.app.orchestration.workflow.WorkflowEventPublisher;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.domain.lane.LaneWorkspace.ReserveSpec;
import com.example.agentweb.domain.orchestration.AgentDelegationRepository;
import com.example.agentweb.domain.orchestration.ExecutionEngineMode;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlan.PlanState;
import com.example.agentweb.domain.orchestration.OrchestrationPlanEventRepository;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.WorkflowPlanEvent;
import com.example.agentweb.domain.orchestration.WorkflowState;
import com.example.agentweb.domain.worktree.WorkspacePathPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link WorkflowPlanAppService} and {@link WorkflowReportService}
 * covering T19 (OQ-1 completion modes & zero push) and T20 (auth/version/idempotency/flag).
 *
 * @author zhourui
 * @since 2026-12-20
 */
class WorkflowPlanAppServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-20T05:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @TempDir
    Path tempDir;

    @Test
    void t19CompleteModesKeepBranchMergeToBaseConflictAndRework() {
        InMemoryPlanRepo repo = new InMemoryPlanRepo();
        LaneProvisioningPort lanePort = mock(LaneProvisioningPort.class);
        WorkflowPlanAppService app = buildService(repo, lanePort, true);

        OrchestrationPlan keepPlan = readyPlan("p-keep", "u1", "lane-1");
        repo.save(keepPlan);
        WorkflowCompleteResponse keepRes = app.completePlan("p-keep", "u1", false,
                new WorkflowCompleteRequest(keepPlan.getVersion(), "KEEP_BRANCH", true, "LGTM"));
        assertEquals("COMPLETED", keepRes.workflowState());
        verify(lanePort).releaseLane("lane-1", "u1", false, false);
        verify(lanePort, never()).mergeLaneToBase(eq("lane-1"), anyString(), anyBoolean());

        OrchestrationPlan conflictPlan = readyPlan("p-conflict", "u1", "lane-2");
        repo.save(conflictPlan);
        when(lanePort.mergeLaneToBase("lane-2", "u1", false)).thenReturn(List.of(
                new LaneMergeToBaseResult("svc-a", "/ws/a", "master", false, true, false,
                        "aaa", null, List.of("a.txt"), "conflict")));
        WorkflowConflictException ex = assertThrows(WorkflowConflictException.class, () ->
                app.completePlan("p-conflict", "u1", false,
                        new WorkflowCompleteRequest(conflictPlan.getVersion(), "MERGE_TO_BASE", true, "merge")));
        assertEquals(1, ex.getMergeResults().size());
        assertEquals(WorkflowState.READY_FOR_REVIEW, repo.findById("p-conflict").orElseThrow().getWorkflowState());
        verify(lanePort, never()).releaseLane(eq("lane-2"), anyString(), anyBoolean(), anyBoolean());

        OrchestrationPlan mergePlan = readyPlan("p-merge", "u1", "lane-3");
        repo.save(mergePlan);
        when(lanePort.mergeLaneToBase("lane-3", "u1", false)).thenReturn(List.of(
                new LaneMergeToBaseResult("svc-a", "/ws/a", "master", true, false, false,
                        "aaa", "bbb", List.of(), "Merged cleanly (local, no push)")));
        WorkflowCompleteResponse mergeRes = app.completePlan("p-merge", "u1", false,
                new WorkflowCompleteRequest(mergePlan.getVersion(), "MERGE_TO_BASE", true, "merge"));
        assertEquals("COMPLETED", mergeRes.workflowState());
        assertEquals("bbb", mergeRes.mergeResults().get(0).commit());

        OrchestrationPlan reworkPlan = readyPlan("p-rework", "u1", "lane-4");
        repo.save(reworkPlan);
        WorkflowCompleteResponse reworkRes = app.completePlan("p-rework", "u1", false,
                new WorkflowCompleteRequest(reworkPlan.getVersion(), "REWORK", false, "fix edge case"));
        assertEquals("EXECUTING_UNITS", reworkRes.workflowState());
    }

    @Test
    void t20EnforcesFeatureFlagIdempotencyOwnershipVersionAndCancelDefault() {
        InMemoryPlanRepo repo = new InMemoryPlanRepo();
        LaneProvisioningPort lanePort = mock(LaneProvisioningPort.class);

        WorkflowPlanAppService disabled = buildService(repo, lanePort, false);
        assertThrows(WorkflowFeatureDisabledException.class, () -> disabled.createPlan("u1",
                new WorkflowCreateRequest("Title", "Req", null, List.of(), "TIERED", false, null, "k1")));

        WorkflowPlanAppService app = buildService(repo, lanePort, true);
        CreateOutcome first = app.createPlan("u1",
                new WorkflowCreateRequest("Task", "Build it", null, List.of(), "TIERED", false, null, "idem-1"));
        CreateOutcome second = app.createPlan("u1",
                new WorkflowCreateRequest("Task", "Build it", null, List.of(), "TIERED", false, null, "idem-1"));
        assertTrue(first.created());
        assertFalse(second.created());
        assertEquals(first.response().id(), second.response().id());

        String planId = first.response().id();
        assertThrows(WorkflowNotFoundException.class, () -> app.cancelPlan(planId, "other", false, null));

        OrchestrationPlan plan = repo.findById(planId).orElseThrow();
        plan.transitionTo(WorkflowState.CLARIFYING, "start", NOW);
        plan.requestClarification("{\"questions\":[{\"id\":\"q1\",\"required\":true}]}", NOW);
        repo.update(plan);
        assertThrows(IllegalArgumentException.class, () -> app.submitClarification(planId, "u1", false,
                new WorkflowClarifyRequest(plan.getVersion(), List.of(new ClarificationAnswer("q2", "x", null)))));
        assertThrows(WorkflowConflictException.class, () -> app.submitClarification(planId, "u1", false,
                new WorkflowClarifyRequest(99L, List.of(new ClarificationAnswer("q1", "yes", null)))));
        app.submitClarification(planId, "u1", false,
                new WorkflowClarifyRequest(plan.getVersion(), List.of(new ClarificationAnswer("q1", "yes", null))));

        plan.markNeedsIntervention("ERR", "boom", NOW);
        plan.bindLane("lane-keep", NOW);
        repo.update(plan);
        assertThrows(WorkflowConflictException.class, () -> app.resumeIntervention(planId, "u1", false,
                new WorkflowResumeRequest(plan.getVersion(), "COMPLETED", "nope", true)));
        assertThrows(WorkflowConflictException.class, () -> app.decideDesign(planId, "approve", "u1", false,
                new WorkflowDesignDecisionRequest(plan.getVersion(), null, false)));

        CancelOutcome cancelled = app.cancelPlan(planId, "u1", false, new WorkflowCancelRequest(null, null, "stop"));
        assertTrue(cancelled.accepted());
        verify(lanePort, never()).releaseLane(anyString(), anyString(), anyBoolean(), anyBoolean());
        CancelOutcome replay = app.cancelPlan(planId, "u1", false, null);
        assertFalse(replay.accepted());
    }

    @Test
    void reportServiceGeneratesArtifactAndTransitionsToReadyForReview() {
        InMemoryPlanRepo repo = new InMemoryPlanRepo();
        OrchestrationPlan plan = OrchestrationPlan.createStateMachine(PlanState.builder()
                .id("plan-rpt").ownerUserId("u1").title("Report Demo").requirementText("Req")
                .executionEngine(ExecutionEngineMode.STATE_MACHINE).hitlPolicy(HitlPolicy.TIERED)
                .createdAt(NOW).build());
        plan.transitionTo(WorkflowState.CLARIFYING, "s", NOW);
        plan.transitionTo(WorkflowState.RESEARCHING, "s", NOW);
        plan.recordResearchDecision(false, NOW);
        plan.transitionTo(WorkflowState.PROVISIONING_LANE, "s", NOW);
        plan.transitionTo(WorkflowState.EXECUTING_UNITS, "s", NOW);
        plan.transitionTo(WorkflowState.TESTING_VERIFYING, "s", NOW);
        plan.transitionTo(WorkflowState.REPORTING, "s", NOW);
        repo.save(plan);

        AgentDelegationRepository delRepo = mock(AgentDelegationRepository.class);
        when(delRepo.findByPlanId("plan-rpt")).thenReturn(List.of());
        LaneQueryService laneQuery = mock(LaneQueryService.class);
        LaneWorkspace lane = LaneWorkspace.reserve(
                new ReserveSpec("lane-r", "plan-rpt", "u1", "rpt", 1, Map.of("svc", 9202)), NOW);
        lane.activate(List.of(), Map.of("svc", 9202), NOW);
        when(laneQuery.findActiveLaneByPlanId("plan-rpt")).thenReturn(Optional.of(lane));
        WorkflowInboxQueryService query = mock(WorkflowInboxQueryService.class);
        when(query.countBuckets(anyString(), anyBoolean(), anyBoolean()))
                .thenReturn(new WorkflowBucketCounts(0, 0, 1, 0));

        WorkflowReportService reportService = new WorkflowReportService(
                repo, delRepo, laneQuery, new WorkflowArtifactStore(tempDir.toString()), query);
        reportService.setEventPublisher(mockPublisher());
        reportService.setClock(CLOCK);

        reportService.handleReporting(plan);
        OrchestrationPlan updated = repo.findById("plan-rpt").orElseThrow();
        assertEquals(WorkflowState.READY_FOR_REVIEW, updated.getWorkflowState());
        assertEquals(1, updated.getArtifacts().size());
        assertEquals("report/final-report.md", updated.getArtifacts().get(0).relativePath());
    }

    @Test
    void createPlanFallsBackToDefaultWorkspaceRootAndRejectsWhenMissing() {
        InMemoryPlanRepo repo = new InMemoryPlanRepo();
        LaneProvisioningPort lanePort = mock(LaneProvisioningPort.class);
        WorkflowPlanAppService app = buildService(repo, lanePort, true);

        CreateOutcome nullRoot = app.createPlan("u1",
                new WorkflowCreateRequest("Null root", "Req", null, List.of(), "TIERED", false, null, "r-null"));
        assertEquals("/ws/default", repo.findById(nullRoot.response().id()).orElseThrow().getWorkspaceRoot());

        CreateOutcome blankRoot = app.createPlan("u1",
                new WorkflowCreateRequest("Blank root", "Req", "   ", List.of(), "TIERED", false, null, "r-blank"));
        assertEquals("/ws/default", repo.findById(blankRoot.response().id()).orElseThrow().getWorkspaceRoot());

        WorkspacePathPolicy emptyPolicy = mock(WorkspacePathPolicy.class);
        when(emptyPolicy.defaultWorkspaceRoot()).thenReturn(Optional.empty());
        WorkflowInboxQueryService query = mock(WorkflowInboxQueryService.class);
        WorkflowPlanAppService noDefaultApp = new WorkflowPlanAppService(repo, query,
                new WorkflowPlanDeps(lanePort, emptyPolicy, mockPublisher(), CLOCK, true));
        assertThrows(IllegalArgumentException.class, () -> noDefaultApp.createPlan("u1",
                new WorkflowCreateRequest("No default", "Req", null, List.of(), "TIERED", false, null, "r-none")));
    }

    @Test
    void submitClarificationEnforcesRequiredWhenJsonUsesQuestionId() {
        InMemoryPlanRepo repo = new InMemoryPlanRepo();
        LaneProvisioningPort lanePort = mock(LaneProvisioningPort.class);
        WorkflowPlanAppService app = buildService(repo, lanePort, true);

        CreateOutcome created = app.createPlan("u1",
                new WorkflowCreateRequest("Clarify", "Req", null, List.of(), "TIERED", false, null, "q-id"));
        String planId = created.response().id();
        OrchestrationPlan plan = repo.findById(planId).orElseThrow();
        plan.transitionTo(WorkflowState.CLARIFYING, "start", NOW);
        plan.requestClarification("{\"questions\":[{\"questionId\":\"q1\",\"prompt\":\"Choose?\",\"required\":true}]}", NOW);
        repo.update(plan);

        assertThrows(IllegalArgumentException.class, () -> app.submitClarification(planId, "u1", false,
                new WorkflowClarifyRequest(plan.getVersion(), List.of(new ClarificationAnswer("other", "x", null)))));

        app.submitClarification(planId, "u1", false,
                new WorkflowClarifyRequest(plan.getVersion(), List.of(new ClarificationAnswer("q1", "JSON", null))));
        assertEquals(WorkflowState.CLARIFYING, repo.findById(planId).orElseThrow().getWorkflowState());
    }

    private WorkflowPlanAppService buildService(InMemoryPlanRepo repo,
                                                LaneProvisioningPort lanePort,
                                                boolean enabled) {
        WorkspacePathPolicy policy = mock(WorkspacePathPolicy.class);
        when(policy.requireExistingDirectory(anyString())).thenAnswer(inv -> inv.getArgument(0));
        when(policy.defaultWorkspaceRoot()).thenReturn(Optional.of("/ws/default"));
        WorkflowInboxQueryService query = mock(WorkflowInboxQueryService.class);
        when(query.countBuckets(anyString(), anyBoolean(), anyBoolean()))
                .thenReturn(new WorkflowBucketCounts(0, 1, 0, 0));
        WorkflowPlanDeps deps = new WorkflowPlanDeps(lanePort, policy, mockPublisher(), CLOCK, enabled);
        return new WorkflowPlanAppService(repo, query, deps);
    }

    private WorkflowEventPublisher mockPublisher() {
        OrchestrationPlanEventRepository eventRepo = mock(OrchestrationPlanEventRepository.class);
        AtomicInteger seq = new AtomicInteger();
        when(eventRepo.append(anyString(), anyString(), anyString(), any()))
                .thenAnswer(inv -> new WorkflowPlanEvent(
                        inv.getArgument(0), seq.incrementAndGet(),
                        inv.getArgument(1), inv.getArgument(2), inv.getArgument(3)));
        when(eventRepo.findAfterSeq(anyString(), anyLong(), any(Integer.class))).thenReturn(List.of());
        return new WorkflowEventPublisher(eventRepo, CLOCK);
    }

    private OrchestrationPlan readyPlan(String id, String owner, String laneId) {
        OrchestrationPlan plan = OrchestrationPlan.createStateMachine(PlanState.builder()
                .id(id).ownerUserId(owner).title("Task " + id).requirementText("Req")
                .executionEngine(ExecutionEngineMode.STATE_MACHINE).hitlPolicy(HitlPolicy.TIERED)
                .createdAt(NOW).build());
        plan.transitionTo(WorkflowState.CLARIFYING, "s", NOW);
        plan.transitionTo(WorkflowState.RESEARCHING, "s", NOW);
        plan.recordResearchDecision(false, NOW);
        plan.transitionTo(WorkflowState.PROVISIONING_LANE, "s", NOW);
        plan.bindLane(laneId, NOW);
        plan.transitionTo(WorkflowState.EXECUTING_UNITS, "s", NOW);
        plan.transitionTo(WorkflowState.TESTING_VERIFYING, "s", NOW);
        plan.transitionTo(WorkflowState.REPORTING, "s", NOW);
        plan.transitionTo(WorkflowState.READY_FOR_REVIEW, "s", NOW);
        return plan;
    }

    /**
     * Minimal in-memory plan repository for U6 unit tests.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    private static final class InMemoryPlanRepo implements OrchestrationPlanRepository {

        private final Map<String, OrchestrationPlan> store = new ConcurrentHashMap<>();

        @Override
        public void save(OrchestrationPlan plan) {
            store.put(plan.getId(), plan);
        }

        @Override
        public void update(OrchestrationPlan plan) {
            store.put(plan.getId(), plan);
            plan.markPersisted();
        }

        @Override
        public Optional<OrchestrationPlan> findByParentRunId(String parentRunId) {
            return Optional.empty();
        }

        @Override
        public Optional<OrchestrationPlan> findById(String id) {
            return Optional.ofNullable(store.get(id));
        }

        @Override
        public Optional<OrchestrationPlan> findByOwnerAndClientRequestId(String ownerUserId, String clientRequestId) {
            return store.values().stream()
                    .filter(p -> ownerUserId.equals(p.getOwnerUserId())
                            && clientRequestId.equals(p.getClientRequestId()))
                    .findFirst();
        }
    }
}
