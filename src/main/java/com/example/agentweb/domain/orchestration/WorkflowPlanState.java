package com.example.agentweb.domain.orchestration;

import lombok.Getter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Encapsulates mutable workflow state-machine fields and transition rules delegated
 * by {@link OrchestrationPlan} so the aggregate root stays cohesive and compact.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Getter
final class WorkflowPlanState {

    private WorkflowState workflowState;
    private boolean designRequired;
    private String laneId;
    private WorkflowRetryCounters retryCounts;
    private List<StageArtifact> artifacts;
    private String clarificationJson;
    private List<String> conflictWarnings;
    private String lastErrorCode;
    private String lastErrorSummary;
    private long lastEventSeq;

    private WorkflowPlanState(OrchestrationPlan.PlanState state, boolean restoring, boolean isStateMachine) {
        this.designRequired = state.designRequired();
        this.laneId = normalizeNullable(state.laneId(), OrchestrationPlan.MAX_TITLE_LENGTH);
        this.retryCounts = state.retryCounts() == null ? WorkflowRetryCounters.empty() : state.retryCounts();
        this.artifacts = state.artifacts() == null ? List.of() : List.copyOf(state.artifacts());
        this.clarificationJson = state.clarificationJson();
        this.conflictWarnings = immutableStrings(state.conflictWarnings());
        this.lastErrorCode = normalizeNullable(state.lastErrorCode(), OrchestrationPlan.MAX_TITLE_LENGTH);
        this.lastErrorSummary = normalizeNullable(state.lastErrorSummary(), OrchestrationPlan.MAX_SUMMARY_LENGTH);
        this.lastEventSeq = Math.max(0L, state.lastEventSeq());
        if (restoring) {
            this.workflowState = isStateMachine
                    ? Objects.requireNonNull(state.workflowState(), "workflowState") : state.workflowState();
        } else {
            this.workflowState = isStateMachine ? WorkflowState.CREATED : null;
        }
    }

    static WorkflowPlanState create(OrchestrationPlan.PlanState state, boolean isStateMachine) {
        return new WorkflowPlanState(state, false, isStateMachine);
    }

    static WorkflowPlanState restore(OrchestrationPlan.PlanState state, boolean isStateMachine) {
        return new WorkflowPlanState(state, true, isStateMachine);
    }

    void transitionTo(WorkflowState targetState) {
        if (!workflowState.canTransitionTo(targetState)) {
            throw new IllegalStateException(
                    "Illegal workflow transition from " + workflowState + " to " + targetState);
        }
        this.workflowState = targetState;
    }

    void requireState(WorkflowState expected) {
        if (this.workflowState != expected) {
            throw new IllegalStateException(
                    "Expected workflow state " + expected + " but was " + this.workflowState);
        }
    }

    void requestClarification(String questionsJson) {
        this.clarificationJson = requireText(questionsJson, "clarificationJson");
        transitionTo(WorkflowState.WAITING_CLARIFICATION);
    }

    void submitClarification(String answersJson) {
        requireState(WorkflowState.WAITING_CLARIFICATION);
        this.clarificationJson = requireText(answersJson, "answersJson");
        transitionTo(WorkflowState.CLARIFYING);
    }

    void recordResearchDecision(boolean required) {
        requireState(WorkflowState.RESEARCHING);
        this.designRequired = required;
        transitionTo(required ? WorkflowState.DESIGNING : WorkflowState.SPLITTING_TASKS);
    }

    int recordRetryAttempt(String phase, boolean isEnvFailure) {
        this.retryCounts = retryCounts.recordAttempt(phase, isEnvFailure);
        return this.retryCounts.logicRetriesFor(phase);
    }

    boolean hasExceededLogicRetryLimit(String phase) {
        return retryCounts.hasExceededLogicLimit(phase);
    }

    void markNeedsIntervention(String code, String summary) {
        this.lastErrorCode = normalizeNullable(code, OrchestrationPlan.MAX_TITLE_LENGTH);
        this.lastErrorSummary = normalizeNullable(summary, OrchestrationPlan.MAX_SUMMARY_LENGTH);
        transitionTo(WorkflowState.NEEDS_INTERVENTION);
    }

    void resumeFromIntervention(WorkflowState targetState, boolean resetRetries) {
        requireState(WorkflowState.NEEDS_INTERVENTION);
        if (targetState == null || !targetState.isResumeTarget()) {
            throw new IllegalArgumentException("Invalid resume target state: " + targetState);
        }
        this.lastErrorCode = null;
        this.lastErrorSummary = null;
        if (resetRetries) {
            this.retryCounts = retryCounts.resetPhase(targetState.name());
            if (targetState == WorkflowState.DESIGNING) {
                this.retryCounts = retryCounts.resetPhase(WorkflowState.DESIGN_VERIFYING.name());
            }
        }
        transitionTo(targetState);
    }

    void bindLane(String newLaneId) {
        this.laneId = requireText(newLaneId, "laneId");
    }

    void addArtifact(StageArtifact artifact) {
        List<StageArtifact> next = new ArrayList<>(this.artifacts);
        next.add(Objects.requireNonNull(artifact, "artifact"));
        this.artifacts = Collections.unmodifiableList(next);
    }

    void updateConflictWarnings(List<String> warnings) {
        this.conflictWarnings = immutableStrings(warnings);
    }

    void recordEventSeq(long seq) {
        if (seq > this.lastEventSeq) {
            this.lastEventSeq = seq;
        }
    }

    static List<String> immutableStrings(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> clean = new ArrayList<>(raw.size());
        for (String item : raw) {
            if (item != null && !item.trim().isEmpty()) {
                clean.add(item.trim());
            }
        }
        return Collections.unmodifiableList(clean);
    }

    static String requireText(String raw, String field) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return raw.trim();
    }

    static String normalizeNullable(String raw, int maxLength) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    static Instant requireNow(Instant now) {
        return Objects.requireNonNull(now, "now");
    }

    static String resolveParentRunId(String raw, boolean stateMachine) {
        return stateMachine ? normalizeNullable(raw, OrchestrationPlan.MAX_TITLE_LENGTH)
                : requireText(raw, "parentRunId");
    }

    static String resolveId(String raw, String parentRunId, boolean stateMachine) {
        if (stateMachine) {
            return requireText(raw, "id");
        }
        return (raw == null || raw.trim().isEmpty()) ? parentRunId : raw.trim();
    }

    static String resolveOwner(String raw, boolean stateMachine, String legacyDefault) {
        if (stateMachine) {
            return requireText(raw, "ownerUserId");
        }
        return (raw == null || raw.trim().isEmpty()) ? legacyDefault : raw.trim();
    }

    static String normalizeOptional(String raw, int maxLength) {
        String normalized = normalizeNullable(raw, maxLength);
        return normalized == null ? "" : normalized;
    }

    static List<OrchestrationPlanStep> initialSteps(List<OrchestrationPlanStep> raw, boolean stateMachine) {
        if (stateMachine && (raw == null || raw.isEmpty())) {
            return List.of();
        }
        return OrchestrationPlanGraphValidator.validateAndAssignStages(raw, OrchestrationPlan.MAX_STEPS);
    }

    static List<OrchestrationPlanStep> restoredSteps(List<OrchestrationPlanStep> raw) {
        return raw == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(raw));
    }
}
