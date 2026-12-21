package com.example.agentweb.infra.orchestration;

import com.example.agentweb.domain.mode.OrchestrationPolicy.PlanExecutionMode;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanStep;
import com.example.agentweb.domain.orchestration.PlanApprovalStatus;
import com.example.agentweb.domain.orchestration.PlanStepCheckpointStatus;
import com.example.agentweb.domain.orchestration.PlanStepType;
import com.example.agentweb.domain.orchestration.StageArtifact;
import com.example.agentweb.domain.orchestration.WorkflowPlanEvent;
import com.example.agentweb.domain.orchestration.WorkflowState;
import com.example.agentweb.infra.database.SqliteInitializer;
import com.example.agentweb.infra.database.SqliteOrchestrationMigration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real SQLite integration tests for {@link SqliteOrchestrationPlanRepository}
 * and {@link SqliteOrchestrationPlanEventRepository}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class SqliteOrchestrationPlanRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-12-20T01:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-20T01:02:00Z");

    @TempDir
    Path tempDir;

    private JdbcTemplate jdbc;
    private SqliteOrchestrationPlanRepository repository;
    private SqliteOrchestrationPlanEventRepository eventRepository;

    @BeforeEach
    void setUp() throws Exception {
        SingleConnectionDataSource ds = new SingleConnectionDataSource(
                "jdbc:sqlite:" + tempDir.resolve("plan.db"), true);
        jdbc = new JdbcTemplate(ds);
        new SqliteInitializer(jdbc).init();
        new SqliteOrchestrationMigration(jdbc).migrate();
        jdbc.update("INSERT INTO chat_session (id, working_dir, agent_type, user_id, created_at) "
                + "VALUES ('sess-1', '/tmp/ws', 'CODEX', 'user-1', '2026-12-20')");
        jdbc.update("INSERT INTO chat_message (id, session_id, role, content, timestamp) "
                + "VALUES (1, 'sess-1', 'user', 'go', '2026-12-20')");
        jdbc.update("INSERT INTO chat_run (id, session_id, user_message_id, idempotency_key, status, "
                + "recall_enabled, created_at, updated_at, last_event_seq) "
                + "VALUES ('run-1', 'sess-1', 1, 'idem-1', 'RUNNING', 0, ?, ?, 0)",
                T0.toEpochMilli(), T0.toEpochMilli());
        repository = new SqliteOrchestrationPlanRepository(jdbc);
        eventRepository = new SqliteOrchestrationPlanEventRepository(jdbc);
    }

    @Test
    void saveUpdateAndOptimisticLockWorkAgainstRealSqlite() {
        OrchestrationPlan plan = OrchestrationPlan.create(
                "run-1", "Initial", PlanExecutionMode.CONFIRM_BEFORE_RUN,
                List.of(OrchestrationPlanStep.builder()
                        .stepId("s1").title("Write core").roleMention("writer")
                        .fileScope(List.of("chain.txt")).build()), T0);
        repository.save(plan);

        OrchestrationPlan copyA = repository.findByParentRunId("run-1").orElseThrow();
        OrchestrationPlan copyB = repository.findByParentRunId("run-1").orElseThrow();
        assertEquals(PlanApprovalStatus.PENDING_APPROVAL, copyA.getApprovalStatus());
        assertEquals(1, copyA.getSteps().get(0).getStageIndex());

        copyA.approve("LGTM", T1);
        repository.update(copyA);

        copyB.reject("stale", T1);
        assertThrows(IllegalStateException.class, () -> repository.update(copyB));

        OrchestrationPlan reloaded = repository.findByParentRunId("run-1").orElseThrow();
        assertEquals(PlanApprovalStatus.APPROVED, reloaded.getApprovalStatus());
        assertEquals("LGTM", reloaded.getApprovalComment());
        assertEquals(T1, reloaded.getDecidedAt());

        jdbc.update("DELETE FROM chat_run WHERE id = ?", "run-1");
        assertTrue(repository.findByParentRunId("run-1").isEmpty());
    }

    @Test
    void roundTripsApprovalGateDeniedPathsAndCheckpoints() {
        OrchestrationPlan plan = OrchestrationPlan.create(
                "run-1", "Gated plan", PlanExecutionMode.AUTO_EXECUTE,
                List.of(
                        OrchestrationPlanStep.builder()
                                .stepId("s1").title("Scout").roleMention("scout")
                                .deniedPaths(List.of("config/locked.json")).build(),
                        OrchestrationPlanStep.builder()
                                .stepId("gate-impl").title("Review design")
                                .stepType(PlanStepType.APPROVAL_GATE)
                                .dependsOn(List.of("s1")).build()), T0);
        repository.save(plan);
        OrchestrationPlan loaded = repository.findByParentRunId("run-1").orElseThrow();
        assertEquals(List.of("config/locked.json"), loaded.getSteps().get(0).getDeniedPaths());
        assertEquals(PlanStepType.APPROVAL_GATE, loaded.getSteps().get(1).getStepType());

        loaded.requestStepApproval("gate-impl", "Ready to implement", List.of("docs/design.md"), T0);
        repository.update(loaded);
        OrchestrationPlan pending = repository.findByParentRunId("run-1").orElseThrow();
        assertEquals(PlanStepCheckpointStatus.PENDING_APPROVAL,
                pending.getStepCheckpoints().get("gate-impl").getStatus());

        pending.approveStep("gate-impl", "Proceed", T1);
        repository.update(pending);
        OrchestrationPlan approved = repository.findByParentRunId("run-1").orElseThrow();
        assertEquals(PlanStepCheckpointStatus.APPROVED,
                approved.getStepCheckpoints().get("gate-impl").getStatus());
        assertEquals("Proceed", approved.getStepCheckpoints().get("gate-impl").getDecisionComment());
        assertEquals(List.of("docs/design.md"), approved.getStepCheckpoints().get("gate-impl").getArtifacts());
    }

    @Test
    void persistsStateMachinePlanAndMonotonicEventStream() {
        OrchestrationPlan plan = OrchestrationPlan.createStateMachine(OrchestrationPlan.PlanState.builder()
                .id("sm-plan-1").ownerUserId("user-1").title("Add parallel lanes")
                .requirementText("Support native lanes").workspaceRoot("/ws/app")
                .targetServices(List.of("svc-a", "svc-b")).hitlPolicy(HitlPolicy.TIERED)
                .clientRequestId("client-req-1").createdAt(T0).build());
        repository.save(plan);

        OrchestrationPlan found = repository.findByOwnerAndClientRequestId("user-1", "client-req-1").orElseThrow();
        assertNull(found.getParentRunId());
        assertEquals(WorkflowState.CREATED, found.getWorkflowState());
        assertEquals(1, repository.findNonTerminalStateMachinePlans().size());

        found.transitionTo(WorkflowState.CLARIFYING, "start", T1);
        found.requestClarification("{\"questions\":[{\"id\":\"q1\"}]}", T1);
        found.recordRetryAttempt("DESIGN_VERIFYING", true);
        found.recordRetryAttempt("DESIGN_VERIFYING", false);
        found.addArtifact(new StageArtifact("CLARIFYING", "CLARIFY",
                "artifacts/clarify.json", "b".repeat(64), "Questions", T1), T1);
        found.updateConflictWarnings(List.of("warn-1"), T1);
        found.bindLane("lane-1", T1);
        repository.update(found);

        WorkflowPlanEvent e1 = eventRepository.append("sm-plan-1", "workflow_state_changed", "{\"s\":1}", T0);
        WorkflowPlanEvent e2 = eventRepository.append("sm-plan-1", "workflow_clarification_requested", "{\"s\":2}", T1);
        assertEquals(1L, e1.seq());
        assertEquals(2L, e2.seq());
        assertEquals(List.of(e2), eventRepository.findAfterSeq("sm-plan-1", 1L, 10));
        assertEquals(2L, eventRepository.findLatestSeq("sm-plan-1"));

        OrchestrationPlan reloaded = repository.findById("sm-plan-1").orElseThrow();
        assertEquals(WorkflowState.WAITING_CLARIFICATION, reloaded.getWorkflowState());
        assertEquals("lane-1", reloaded.getLaneId());
        assertEquals(1, reloaded.getRetryCounts().envRetriesFor("DESIGN_VERIFYING"));
        assertEquals(1, reloaded.getRetryCounts().logicRetriesFor("DESIGN_VERIFYING"));
        assertEquals(1, reloaded.getArtifacts().size());
        assertEquals(List.of("warn-1"), reloaded.getConflictWarnings());
        assertEquals(2L, reloaded.getLastEventSeq());
    }
}
