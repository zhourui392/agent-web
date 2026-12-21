package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanDetail;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanListResponse;
import com.example.agentweb.domain.orchestration.ExecutionEngineMode;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlan.PlanState;
import com.example.agentweb.domain.orchestration.WorkflowState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real SQLite tests for {@link SqliteWorkflowInboxQueryService} covering T20 isolation and T21 four-bucket counts.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class SqliteWorkflowInboxQueryServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-20T05:00:00Z");

    @TempDir
    Path tempDir;

    private SqliteOrchestrationPlanRepository planRepo;
    private SqliteWorkflowInboxQueryService queryService;

    @BeforeEach
    void setUp() throws Exception {
        SingleConnectionDataSource ds = new SingleConnectionDataSource(
                "jdbc:sqlite:" + tempDir.resolve("inbox.db"), true);
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        String schemaSql = Files.readString(Path.of("src/main/resources/schema.sql"), StandardCharsets.UTF_8);
        for (String statement : schemaSql.split(";")) {
            String trimmed = statement.trim();
            if (!trimmed.isEmpty()) {
                jdbc.execute(trimmed);
            }
        }
        planRepo = new SqliteOrchestrationPlanRepository(jdbc);
        queryService = new SqliteWorkflowInboxQueryService(jdbc);
    }

    @Test
    void computesFourBucketCountsAndEnforcesOwnerVsAdminScope() {
        OrchestrationPlan action = makePlan("p-action", "u1", WorkflowState.WAITING_CLARIFICATION);
        OrchestrationPlan running = makePlan("p-running", "u1", WorkflowState.RESEARCHING);
        OrchestrationPlan review = makePlan("p-review", "u1", WorkflowState.READY_FOR_REVIEW);
        OrchestrationPlan done = makePlan("p-done", "u1", WorkflowState.COMPLETED);
        OrchestrationPlan otherUser = makePlan("p-other", "u2", WorkflowState.WAITING_DESIGN_APPROVAL);

        planRepo.save(action);
        planRepo.save(running);
        planRepo.save(review);
        planRepo.save(done);
        planRepo.save(otherUser);

        WorkflowPlanListResponse u1All = queryService.listPlans("u1", false, "ALL", 50, "all");
        assertEquals(1, u1All.counts().actionRequired());
        assertEquals(1, u1All.counts().running());
        assertEquals(1, u1All.counts().review());
        assertEquals(1, u1All.counts().archived());
        assertEquals(4, u1All.items().size());

        WorkflowPlanListResponse u1Review = queryService.listPlans("u1", false, "REVIEW", 50, "mine");
        assertEquals(1, u1Review.items().size());
        assertEquals("p-review", u1Review.items().get(0).id());

        WorkflowPlanListResponse adminAll = queryService.listPlans("admin", true, "ALL", 50, "all");
        assertEquals(2, adminAll.counts().actionRequired());
        assertEquals(5, adminAll.items().size());

        assertFalse(queryService.canAccessPlan("p-other", "u1", false));
        assertTrue(queryService.canAccessPlan("p-other", "admin", true));
        assertTrue(queryService.getPlanDetail("p-other", "u1", false).isEmpty());
        Optional<WorkflowPlanDetail> detail = queryService.getPlanDetail("p-review", "u1", false);
        assertTrue(detail.isPresent());
        assertTrue(detail.get().availableActions().contains("complete_keep_branch"));
    }

    private OrchestrationPlan makePlan(String id, String owner, WorkflowState target) {
        OrchestrationPlan plan = OrchestrationPlan.createStateMachine(PlanState.builder()
                .id(id).ownerUserId(owner).title("Plan " + id).requirementText("Req")
                .executionEngine(ExecutionEngineMode.STATE_MACHINE).hitlPolicy(HitlPolicy.TIERED)
                .createdAt(T0).build());
        if (target == WorkflowState.WAITING_CLARIFICATION) {
            plan.transitionTo(WorkflowState.CLARIFYING, "s", T0);
            plan.requestClarification("{\"questions\":[]}", T0);
        } else if (target == WorkflowState.RESEARCHING) {
            plan.transitionTo(WorkflowState.CLARIFYING, "s", T0);
            plan.transitionTo(WorkflowState.RESEARCHING, "s", T0);
        } else if (target == WorkflowState.WAITING_DESIGN_APPROVAL) {
            plan.transitionTo(WorkflowState.CLARIFYING, "s", T0);
            plan.transitionTo(WorkflowState.RESEARCHING, "s", T0);
            plan.recordResearchDecision(true, T0);
            plan.transitionTo(WorkflowState.DESIGN_VERIFYING, "s", T0);
            plan.transitionTo(WorkflowState.WAITING_DESIGN_APPROVAL, "s", T0);
        } else if (target == WorkflowState.READY_FOR_REVIEW || target == WorkflowState.COMPLETED) {
            plan.transitionTo(WorkflowState.CLARIFYING, "s", T0);
            plan.transitionTo(WorkflowState.RESEARCHING, "s", T0);
            plan.recordResearchDecision(false, T0);
            plan.transitionTo(WorkflowState.PROVISIONING_LANE, "s", T0);
            plan.transitionTo(WorkflowState.EXECUTING_UNITS, "s", T0);
            plan.transitionTo(WorkflowState.TESTING_VERIFYING, "s", T0);
            plan.transitionTo(WorkflowState.REPORTING, "s", T0);
            plan.transitionTo(WorkflowState.READY_FOR_REVIEW, "s", T0);
            if (target == WorkflowState.COMPLETED) {
                plan.complete("done", T0);
            }
        }
        return plan;
    }
}
