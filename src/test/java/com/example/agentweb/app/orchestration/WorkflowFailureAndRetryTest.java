package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.orchestration.WorkflowFailureClassifier.FailureTrack;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.WorkflowState;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies dual-track classification separating transient environment failures from
 * logical rework caps (T10).
 *
 * @author zhourui
 * @since 2026-12-20
 */
class WorkflowFailureAndRetryTest {

    private static final Instant T0 = Instant.parse("2026-12-20T02:00:00Z");
    private final WorkflowFailureClassifier classifier = new WorkflowFailureClassifier();

    @Test
    void separatesEnvFailuresFromLogicRejectionsAndEnforcesDesignCap() {
        assertEquals(FailureTrack.ENVIRONMENT, classifier.classify("HTTP_429", "rate limit exceeded"));
        assertEquals(FailureTrack.ENVIRONMENT, classifier.classify(null, "socket hang up / connection reset"));
        assertEquals(FailureTrack.ENVIRONMENT, classifier.classify("DELEGATION_TIMEOUT", "timed out"));
        assertEquals(FailureTrack.LOGIC, classifier.classify("DESIGN_REVIEW_REJECTED", "P1 missing rollback"));
        assertEquals(FailureTrack.LOGIC, classifier.classify("UNKNOWN_BUG", "assertion failed"));

        OrchestrationPlan plan = OrchestrationPlan.createStateMachine(OrchestrationPlan.PlanState.builder()
                .id("p-t10").ownerUserId("u1").title("Retry test").requirementText("req")
                .targetServices(List.of()).hitlPolicy(HitlPolicy.TIERED).createdAt(T0).build());
        plan.transitionTo(WorkflowState.CLARIFYING, "s", T0);
        plan.transitionTo(WorkflowState.RESEARCHING, "s", T0);
        plan.recordResearchDecision(true, T0);
        plan.transitionTo(WorkflowState.DESIGN_VERIFYING, "s", T0);

        // Two consecutive 429 env failures do not consume logic retry budget
        boolean env1 = classifier.isEnvironmentFailure("429", "too many requests");
        boolean env2 = classifier.isEnvironmentFailure("503", "service unavailable");
        assertEquals(0, plan.recordRetryAttempt("DESIGN_VERIFYING", env1));
        assertEquals(0, plan.recordRetryAttempt("DESIGN_VERIFYING", env2));
        assertEquals(2, plan.getRetryCounts().envRetriesFor("DESIGN_VERIFYING"));
        assertFalse(plan.hasExceededLogicRetryLimit("DESIGN_VERIFYING"));

        // Three P1 logical rejections exceed cap (> 2) -> NEEDS_INTERVENTION
        assertEquals(1, plan.recordRetryAttempt("DESIGN_VERIFYING", false));
        assertEquals(2, plan.recordRetryAttempt("DESIGN_VERIFYING", false));
        assertFalse(plan.hasExceededLogicRetryLimit("DESIGN_VERIFYING"));
        assertEquals(3, plan.recordRetryAttempt("DESIGN_VERIFYING", false));
        assertTrue(plan.hasExceededLogicRetryLimit("DESIGN_VERIFYING"));

        plan.markNeedsIntervention("DESIGN_RETRY_EXCEEDED", "3 P1 rejections", T0);
        assertEquals(WorkflowState.NEEDS_INTERVENTION, plan.getWorkflowState());
    }
}
