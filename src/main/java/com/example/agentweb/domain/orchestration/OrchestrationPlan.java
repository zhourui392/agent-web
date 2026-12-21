package com.example.agentweb.domain.orchestration;

import com.example.agentweb.domain.mode.OrchestrationPolicy.PlanExecutionMode;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Aggregate root for legacy MCP and backend state-machine orchestration plans.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Getter
public final class OrchestrationPlan {

    /** Maximum steps or task units allowed in a single plan revision. */
    public static final int MAX_STEPS = 50;
    /** Maximum plan summary length. */
    public static final int MAX_SUMMARY_LENGTH = 1000;
    /** Maximum approval comment length. */
    public static final int MAX_COMMENT_LENGTH = 1000;
    /** Maximum task title length. */
    public static final int MAX_TITLE_LENGTH = 120;
    /** Maximum natural-language requirement length. */
    public static final int MAX_REQUIREMENT_LENGTH = 8000;
    private static final String LEGACY_OWNER = "legacy";

    private final String id;
    private final String parentRunId;
    private final String ownerUserId;
    private final String title;
    private final String requirementText;
    private final String workspaceRoot;
    private final List<String> targetServices;
    private final ExecutionEngineMode executionEngine;
    private final HitlPolicy hitlPolicy;
    private final String clientRequestId;
    private final PlanExecutionMode approvalMode;
    private final Instant createdAt;
    private final WorkflowPlanState workflow;
    private int revision;
    private String summary;
    private PlanApprovalStatus approvalStatus;
    private String approvalComment;
    private List<OrchestrationPlanStep> steps;
    private Map<String, PlanStepCheckpoint> stepCheckpoints;
    private long version;
    private long loadedVersion;
    private Instant updatedAt;
    private Instant decidedAt;

    private OrchestrationPlan(PlanState s, boolean restoring) {
        this.executionEngine = s.executionEngine() == null ? ExecutionEngineMode.LEGACY_MCP : s.executionEngine();
        boolean sm = this.executionEngine == ExecutionEngineMode.STATE_MACHINE;
        this.parentRunId = WorkflowPlanState.resolveParentRunId(s.parentRunId(), sm);
        this.id = WorkflowPlanState.resolveId(s.id(), this.parentRunId, sm);
        this.ownerUserId = WorkflowPlanState.resolveOwner(s.ownerUserId(), sm, LEGACY_OWNER);
        this.title = WorkflowPlanState.normalizeOptional(s.title(), MAX_TITLE_LENGTH);
        this.requirementText = WorkflowPlanState.normalizeOptional(s.requirementText(), MAX_REQUIREMENT_LENGTH);
        this.workspaceRoot = WorkflowPlanState.normalizeNullable(s.workspaceRoot(), MAX_SUMMARY_LENGTH);
        this.targetServices = WorkflowPlanState.immutableStrings(s.targetServices());
        this.hitlPolicy = s.hitlPolicy() == null ? HitlPolicy.TIERED : s.hitlPolicy();
        this.clientRequestId = WorkflowPlanState.normalizeNullable(s.clientRequestId(), MAX_TITLE_LENGTH);
        this.approvalMode = s.approvalMode() == null ? PlanExecutionMode.AUTO_EXECUTE : s.approvalMode();
        this.createdAt = Objects.requireNonNull(s.createdAt(), "createdAt");
        this.summary = WorkflowPlanState.normalizeOptional(s.summary(), MAX_SUMMARY_LENGTH);
        this.workflow = restoring ? WorkflowPlanState.restore(s, sm) : WorkflowPlanState.create(s, sm);
        if (restoring) {
            applyRestored(s);
        } else {
            this.revision = 1;
            this.steps = WorkflowPlanState.initialSteps(s.steps(), sm);
            this.stepCheckpoints = Collections.emptyMap();
            this.approvalStatus = this.approvalMode == PlanExecutionMode.CONFIRM_BEFORE_RUN
                    ? PlanApprovalStatus.PENDING_APPROVAL : PlanApprovalStatus.NOT_REQUIRED;
            this.updatedAt = this.createdAt;
        }
    }

    private void applyRestored(PlanState s) {
        if (s.revision() < 1) {
            throw new IllegalArgumentException("revision must be >= 1");
        }
        this.revision = s.revision();
        this.approvalStatus = Objects.requireNonNull(s.approvalStatus(), "approvalStatus");
        this.approvalComment = WorkflowPlanState.normalizeNullable(s.approvalComment(), MAX_COMMENT_LENGTH);
        this.steps = WorkflowPlanState.restoredSteps(s.steps());
        this.stepCheckpoints = OrchestrationPlanCheckpoints.immutable(s.stepCheckpoints());
        this.version = Math.max(0L, s.version());
        this.loadedVersion = this.version;
        this.updatedAt = s.updatedAt() == null ? this.createdAt : s.updatedAt();
        this.decidedAt = s.decidedAt();
    }

    /** Creates a legacy MCP plan at revision 1.
     * @param parentRunId parent run ID
     * @param summary summary
     * @param approvalMode execution mode
     * @param steps plan steps
     * @param now timestamp
     * @return new plan */
    public static OrchestrationPlan create(String parentRunId, String summary, PlanExecutionMode approvalMode,
                                           List<OrchestrationPlanStep> steps, Instant now) {
        return new OrchestrationPlan(PlanState.builder()
                .id(parentRunId).parentRunId(parentRunId).ownerUserId(LEGACY_OWNER)
                .executionEngine(ExecutionEngineMode.LEGACY_MCP)
                .summary(summary).approvalMode(approvalMode).steps(steps).createdAt(now).build(), false);
    }

    /** Creates a {@code STATE_MACHINE} plan in {@link WorkflowState#CREATED}.
     * @param state creation snapshot
     * @return new state-machine plan */
    public static OrchestrationPlan createStateMachine(PlanState state) {
        Objects.requireNonNull(state, "state");
        return new OrchestrationPlan(PlanState.builder()
                .id(state.id()).parentRunId(state.parentRunId()).ownerUserId(state.ownerUserId())
                .title(state.title()).requirementText(state.requirementText())
                .workspaceRoot(state.workspaceRoot()).targetServices(state.targetServices())
                .executionEngine(ExecutionEngineMode.STATE_MACHINE).hitlPolicy(state.hitlPolicy())
                .designRequired(state.designRequired()).clientRequestId(state.clientRequestId())
                .summary(state.summary()).approvalMode(PlanExecutionMode.AUTO_EXECUTE)
                .steps(state.steps()).createdAt(state.createdAt()).build(), false);
    }

    /** Restores a persisted plan without bumping optimistic version.
     * @param state persisted snapshot
     * @return restored plan */
    public static OrchestrationPlan restore(PlanState state) {
        return new OrchestrationPlan(Objects.requireNonNull(state, "state"), true);
    }

    /** @return current workflow state */
    public WorkflowState getWorkflowState() { return workflow.getWorkflowState(); }
    /** @return whether design is required */
    public boolean isDesignRequired() { return workflow.isDesignRequired(); }
    /** @return provisioned lane ID */
    public String getLaneId() { return workflow.getLaneId(); }
    /** @return dual-track retry counters */
    public WorkflowRetryCounters getRetryCounts() { return workflow.getRetryCounts(); }
    /** @return stage artifact list */
    public List<StageArtifact> getArtifacts() { return workflow.getArtifacts(); }
    /** @return clarification JSON */
    public String getClarificationJson() { return workflow.getClarificationJson(); }
    /** @return conflict warnings */
    public List<String> getConflictWarnings() { return workflow.getConflictWarnings(); }
    /** @return last error code */
    public String getLastErrorCode() { return workflow.getLastErrorCode(); }
    /** @return last error summary */
    public String getLastErrorSummary() { return workflow.getLastErrorSummary(); }
    /** @return latest event sequence */
    public long getLastEventSeq() { return workflow.getLastEventSeq(); }

    /** Transitions state machine.
     * @param target target state
     * @param reason transition reason
     * @param now timestamp */
    public void transitionTo(WorkflowState target, String reason, Instant now) {
        requireStateMachine(); workflow.transitionTo(target); touch(now);
    }
    /** Parks for clarification.
     * @param questionsJson questions JSON
     * @param now timestamp */
    public void requestClarification(String questionsJson, Instant now) {
        requireStateMachine(); workflow.requestClarification(questionsJson); touch(now);
    }
    /** Submits clarification answers.
     * @param answersJson answers JSON
     * @param now timestamp */
    public void submitClarification(String answersJson, Instant now) {
        requireStateMachine(); workflow.submitClarification(answersJson); touch(now);
    }
    /** Records research design decision.
     * @param required design mandatory
     * @param now timestamp */
    public void recordResearchDecision(boolean required, Instant now) {
        requireStateMachine(); workflow.recordResearchDecision(required); touch(now);
    }
    /** Approves design.
     * @param comment note
     * @param now timestamp */
    public void approveDesign(String comment, Instant now) {
        requireStateMachine(); workflow.requireState(WorkflowState.WAITING_DESIGN_APPROVAL);
        recordDecision(comment, now); workflow.transitionTo(WorkflowState.SPLITTING_TASKS);
    }
    /** Rejects design.
     * @param comment note
     * @param now timestamp */
    public void rejectDesign(String comment, Instant now) {
        requireStateMachine(); workflow.requireState(WorkflowState.WAITING_DESIGN_APPROVAL);
        recordDecision(comment, now); workflow.transitionTo(WorkflowState.DESIGNING);
    }
    /** Records retry attempt.
     * @param phase phase key
     * @param isEnvFailure env flag
     * @return logical retry count */
    public int recordRetryAttempt(String phase, boolean isEnvFailure) {
        requireStateMachine(); this.version++; return workflow.recordRetryAttempt(phase, isEnvFailure);
    }
    /** Checks logical retry cap.
     * @param phase phase key
     * @return {@code true} if exceeded */
    public boolean hasExceededLogicRetryLimit(String phase) { return workflow.hasExceededLogicRetryLimit(phase); }
    /** Marks needs intervention.
     * @param code error code
     * @param errSummary error summary
     * @param now timestamp */
    public void markNeedsIntervention(String code, String errSummary, Instant now) {
        requireStateMachine(); workflow.markNeedsIntervention(code, errSummary); touch(now);
    }
    /** Resumes from intervention.
     * @param target target state
     * @param note operator note
     * @param resetRetries reset retries flag
     * @param now timestamp */
    public void resumeFromIntervention(WorkflowState target, String note, boolean resetRetries, Instant now) {
        requireStateMachine(); workflow.resumeFromIntervention(target, resetRetries);
        this.approvalComment = WorkflowPlanState.normalizeNullable(note, MAX_COMMENT_LENGTH); touch(now);
    }
    /** Completes acceptance.
     * @param comment note
     * @param now timestamp */
    public void complete(String comment, Instant now) {
        requireStateMachine(); workflow.requireState(WorkflowState.READY_FOR_REVIEW);
        recordDecision(comment, now); workflow.transitionTo(WorkflowState.COMPLETED);
    }
    /** Requests rework.
     * @param comment note
     * @param now timestamp */
    public void requestRework(String comment, Instant now) {
        requireStateMachine(); workflow.requireState(WorkflowState.READY_FOR_REVIEW);
        recordDecision(comment, now); workflow.transitionTo(WorkflowState.EXECUTING_UNITS);
    }
    /** Cancels plan.
     * @param reason reason
     * @param now timestamp */
    public void cancel(String reason, Instant now) {
        requireStateMachine(); this.approvalComment = WorkflowPlanState.normalizeNullable(reason, MAX_COMMENT_LENGTH);
        workflow.transitionTo(WorkflowState.CANCELLED); touch(now);
    }
    /** Binds lane ID.
     * @param newLaneId lane ID
     * @param now timestamp */
    public void bindLane(String newLaneId, Instant now) {
        requireStateMachine(); workflow.bindLane(newLaneId); touch(now);
    }
    /** Replaces task units.
     * @param validatedSteps steps
     * @param now timestamp */
    public void replaceTaskUnits(List<OrchestrationPlanStep> validatedSteps, Instant now) {
        requireStateMachine();
        this.steps = OrchestrationPlanGraphValidator.validateAndAssignStages(validatedSteps, MAX_STEPS); touch(now);
    }
    /** Appends stage artifact.
     * @param artifact artifact
     * @param now timestamp */
    public void addArtifact(StageArtifact artifact, Instant now) {
        requireStateMachine(); workflow.addArtifact(artifact); touch(now);
    }
    /** Replaces conflict warnings.
     * @param warnings warnings
     * @param now timestamp */
    public void updateConflictWarnings(List<String> warnings, Instant now) {
        requireStateMachine(); workflow.updateConflictWarnings(warnings); touch(now);
    }
    /** Updates cached event seq.
     * @param seq latest seq */
    public void recordEventSeq(long seq) { workflow.recordEventSeq(seq); }

    /** Revises legacy plan steps.
     * @param newSummary summary
     * @param newSteps steps
     * @param now timestamp */
    public void revise(String newSummary, List<OrchestrationPlanStep> newSteps, Instant now) {
        this.steps = OrchestrationPlanGraphValidator.validateAndAssignStages(newSteps, MAX_STEPS);
        this.summary = WorkflowPlanState.normalizeOptional(newSummary, MAX_SUMMARY_LENGTH);
        this.stepCheckpoints = Collections.emptyMap();
        this.revision++;
        if (this.approvalMode == PlanExecutionMode.CONFIRM_BEFORE_RUN) {
            this.approvalStatus = PlanApprovalStatus.PENDING_APPROVAL;
            this.approvalComment = null;
            this.decidedAt = null;
        }
        touch(now);
    }

    /** Approves legacy plan.
     * @param comment note
     * @param now timestamp */
    public void approve(String comment, Instant now) {
        requirePendingApproval(); this.approvalStatus = PlanApprovalStatus.APPROVED; recordDecision(comment, now);
    }

    /** Rejects legacy plan.
     * @param comment note
     * @param now timestamp */
    public void reject(String comment, Instant now) {
        requirePendingApproval(); this.approvalStatus = PlanApprovalStatus.REJECTED; recordDecision(comment, now);
    }

    /** Finds step by ID.
     * @param stepId step ID
     * @return matching step */
    public Optional<OrchestrationPlanStep> findStep(String stepId) {
        if (stepId == null || stepId.trim().isEmpty()) {
            return Optional.empty();
        }
        String trimmed = stepId.trim();
        return steps.stream().filter(step -> step.getStepId().equals(trimmed)).findFirst();
    }

    /** Checks step presence.
     * @param stepId step ID
     * @return {@code true} if present */
    public boolean hasStep(String stepId) { return findStep(stepId).isPresent(); }

    /** Requests step approval checkpoint.
     * @param stepId step ID
     * @param cpSummary summary
     * @param cpFiles artifacts
     * @param now timestamp
     * @return checkpoint */
    public PlanStepCheckpoint requestStepApproval(String stepId, String cpSummary, List<String> cpFiles, Instant now) {
        PlanStepCheckpoint candidate = OrchestrationPlanCheckpoints.requestApproval(this, stepId, cpSummary, cpFiles, now);
        if (candidate != stepCheckpoints.get(candidate.getStepId())) {
            this.stepCheckpoints = OrchestrationPlanCheckpoints.put(stepCheckpoints, candidate); touch(now);
        }
        return candidate;
    }

    /** Approves pending checkpoint.
     * @param stepId step ID
     * @param comment note
     * @param now timestamp
     * @return checkpoint */
    public PlanStepCheckpoint approveStep(String stepId, String comment, Instant now) {
        PlanStepCheckpoint updated = OrchestrationPlanCheckpoints.requirePending(this, stepId).approve(comment, now);
        this.stepCheckpoints = OrchestrationPlanCheckpoints.put(stepCheckpoints, updated); touch(now); return updated;
    }

    /** Rejects pending checkpoint.
     * @param stepId step ID
     * @param comment note
     * @param now timestamp
     * @return checkpoint */
    public PlanStepCheckpoint rejectStep(String stepId, String comment, Instant now) {
        PlanStepCheckpoint updated = OrchestrationPlanCheckpoints.requirePending(this, stepId).reject(comment, now);
        this.stepCheckpoints = OrchestrationPlanCheckpoints.put(stepCheckpoints, updated); touch(now); return updated;
    }

    /** Enforces legacy approval mode. */
    public void requireExecutionAllowed() {
        if (approvalMode == PlanExecutionMode.CONFIRM_BEFORE_RUN && approvalStatus != PlanApprovalStatus.APPROVED) {
            throw new IllegalStateException("Plan approval required (status: " + approvalStatus + ")");
        }
    }

    /** Validates step spawn eligibility.
     * @param stepId step ID
     * @param succeededStepIds completed step IDs */
    public void requireStepEligibleForSpawn(String stepId, Set<String> succeededStepIds) {
        OrchestrationPlanCheckpoints.requireEligibleForSpawn(this, stepId, succeededStepIds);
    }

    /** Computes DAG advancement state.
     * @param latestStepStatuses latest statuses
     * @return advancement snapshot */
    public PlanAdvancementState computeAdvancement(Map<String, DelegationStatus> latestStepStatuses) {
        return OrchestrationPlanAdvancementCalculator.compute(this, latestStepStatuses);
    }

    /** Synchronizes {@code loadedVersion} after persistence. */
    public void markPersisted() { this.loadedVersion = this.version; }

    private void touch(Instant now) { this.updatedAt = WorkflowPlanState.requireNow(now); this.version++; }
    private void recordDecision(String comment, Instant now) {
        this.approvalComment = WorkflowPlanState.normalizeNullable(comment, MAX_COMMENT_LENGTH);
        this.decidedAt = WorkflowPlanState.requireNow(now); touch(now);
    }
    private void requireStateMachine() {
        if (executionEngine != ExecutionEngineMode.STATE_MACHINE) {
            throw new IllegalStateException("Operation requires STATE_MACHINE execution engine: " + id);
        }
    }
    private void requirePendingApproval() {
        if (approvalStatus != PlanApprovalStatus.PENDING_APPROVAL) {
            throw new IllegalStateException("Plan is not waiting for approval (status: " + approvalStatus + ")");
        }
    }

    /** Domain exception for step spawn gating.
     * @author zhourui
     * @since 2026-12-20 */
    @Getter
    public static final class StepEligibilityException extends IllegalStateException {
        private final String errorCode;

        /** Constructs exception.
         * @param errorCode code
         * @param message explanation */
        public StepEligibilityException(String errorCode, String message) {
            super(message); this.errorCode = errorCode;
        }
    }

    /** Snapshot record for creating or restoring an {@link OrchestrationPlan}.
     * @param id plan primary key
     * @param parentRunId nullable ChatRun ID
     * @param ownerUserId owner user ID
     * @param title task title
     * @param requirementText requirement text
     * @param workspaceRoot workspace root
     * @param targetServices target service list
     * @param executionEngine execution engine mode
     * @param workflowState workflow state
     * @param hitlPolicy HITL policy
     * @param designRequired design required flag
     * @param laneId bound lane ID
     * @param clientRequestId idempotency key
     * @param retryCounts dual-track retry counters
     * @param artifacts stage artifacts
     * @param clarificationJson clarification JSON
     * @param conflictWarnings conflict warnings
     * @param lastErrorCode last error code
     * @param lastErrorSummary last error summary
     * @param lastEventSeq latest event seq
     * @param revision plan revision
     * @param summary plan summary
     * @param approvalMode legacy execution mode
     * @param approvalStatus legacy approval status
     * @param approvalComment approval comment
     * @param steps plan steps
     * @param stepCheckpoints step checkpoints
     * @param version optimistic version
     * @param createdAt created time
     * @param updatedAt updated time
     * @param decidedAt decided time
     * @author zhourui
     * @since 2026-12-20 */
    @Builder(builderClassName = "Builder")
    public record PlanState(
            String id, String parentRunId, String ownerUserId, String title, String requirementText,
            String workspaceRoot, List<String> targetServices, ExecutionEngineMode executionEngine,
            WorkflowState workflowState, HitlPolicy hitlPolicy, boolean designRequired,
            String laneId, String clientRequestId, WorkflowRetryCounters retryCounts,
            List<StageArtifact> artifacts, String clarificationJson, List<String> conflictWarnings,
            String lastErrorCode, String lastErrorSummary, long lastEventSeq,
            int revision, String summary, PlanExecutionMode approvalMode,
            PlanApprovalStatus approvalStatus, String approvalComment,
            List<OrchestrationPlanStep> steps, Map<String, PlanStepCheckpoint> stepCheckpoints,
            long version, Instant createdAt, Instant updatedAt, Instant decidedAt) {
    }
}
