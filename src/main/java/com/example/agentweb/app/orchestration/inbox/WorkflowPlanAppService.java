package com.example.agentweb.app.orchestration.inbox;

import com.example.agentweb.app.lane.LaneModels.LaneMergeToBaseResult;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowBucketCounts;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCancelRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowClarifyRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCompleteRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCompleteResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCreateRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCreateResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowDesignDecisionRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowMergeResult;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowResumeRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowTransitionResponse;
import com.example.agentweb.app.orchestration.workflow.WorkflowEventPublisher;
import com.example.agentweb.domain.orchestration.ExecutionEngineMode;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlan.PlanState;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.WorkflowState;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Application service handling all state-machine workflow plan mutations:
 * creation, clarification submission, design approval/rejection, intervention resume,
 * acceptance completion ({@code KEEP_BRANCH}/{@code MERGE_TO_BASE}/{@code REWORK}), and cancel.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Service
public class WorkflowPlanAppService {

    private final OrchestrationPlanRepository planRepository;
    private final WorkflowInboxQueryService queryService;
    private final WorkflowPlanDeps deps;
    private WorkflowEngineTrigger engineTrigger;

    /**
     * Constructs the workflow plan application service.
     *
     * @param planRepository plan repository
     * @param queryService   inbox query service
     * @param deps           bundled adapters and feature flag
     */
    public WorkflowPlanAppService(OrchestrationPlanRepository planRepository,
                                  WorkflowInboxQueryService queryService,
                                  WorkflowPlanDeps deps) {
        this.planRepository = Objects.requireNonNull(planRepository, "planRepository");
        this.queryService = Objects.requireNonNull(queryService, "queryService");
        this.deps = Objects.requireNonNull(deps, "deps");
    }

    /**
     * Optional setter wiring the asynchronous state-machine trigger without circular dependencies.
     *
     * @param engineTrigger engine trigger callback
     */
    @Autowired(required = false)
    public void setEngineTrigger(WorkflowEngineTrigger engineTrigger) {
        this.engineTrigger = engineTrigger;
    }

    /**
     * Creates a new {@code STATE_MACHINE} plan or returns the existing one for duplicate {@code clientRequestId}.
     *
     * @param userId  owner user ID
     * @param request create payload
     * @return creation outcome distinguishing HTTP 201 vs idempotent HTTP 200
     */
    public CreateOutcome createPlan(String userId, WorkflowCreateRequest request) {
        if (!deps.stateMachineEnabled()) {
            throw new WorkflowFeatureDisabledException("State-machine orchestration is disabled");
        }
        validateCreateRequest(request);
        String validatedRoot = validateOptionalWorkspaceRoot(request.workspaceRoot());
        String clientReqId = blankToNull(request.clientRequestId());
        if (clientReqId != null) {
            Optional<OrchestrationPlan> existing = planRepository.findByOwnerAndClientRequestId(userId, clientReqId);
            if (existing.isPresent()) {
                return new CreateOutcome(toCreateResponse(existing.get()), false);
            }
        }
        Instant now = deps.clock().instant();
        OrchestrationPlan plan = OrchestrationPlan.createStateMachine(PlanState.builder()
                .id("plan-" + UUID.randomUUID())
                .ownerUserId(userId)
                .title(request.title().trim())
                .requirementText(request.requirementText().trim())
                .workspaceRoot(validatedRoot)
                .targetServices(request.targetServices() == null ? List.of() : request.targetServices())
                .executionEngine(ExecutionEngineMode.STATE_MACHINE)
                .hitlPolicy(parseHitlPolicy(request.hitlPolicy()))
                .designRequired(Boolean.TRUE.equals(request.forceDesign()))
                .clientRequestId(clientReqId)
                .createdAt(now)
                .build());
        planRepository.save(plan);
        publishStateChange(plan, Map.of("reason", "created"));
        kickEngine(plan.getId());
        return new CreateOutcome(toCreateResponse(plan), true);
    }

    /**
     * Submits clarification answers for a plan parked in {@link WorkflowState#WAITING_CLARIFICATION}.
     *
     * @param planId  plan ID
     * @param userId  caller user ID
     * @param isAdmin whether caller has ADMIN role
     * @param request clarification submission
     * @return updated transition response
     */
    public WorkflowTransitionResponse submitClarification(String planId, String userId,
                                                          boolean isAdmin, WorkflowClarifyRequest request) {
        OrchestrationPlan plan = requireAccessiblePlan(planId, userId, isAdmin);
        requireVersionAndState(plan, request == null ? null : request.expectedVersion(),
                WorkflowState.WAITING_CLARIFICATION);
        Instant now = deps.clock().instant();
        String mergedJson = WorkflowClarificationValidator.validateAndMerge(
                plan.getClarificationJson(), request.answers(), now);
        plan.submitClarification(mergedJson, now);
        persistOptimistic(plan);
        publishStateChange(plan, Map.of("reason", "clarification_submitted"));
        kickEngine(plan.getId());
        return toTransitionResponse(plan);
    }

    /**
     * Approves or rejects a design parked in {@link WorkflowState#WAITING_DESIGN_APPROVAL}.
     *
     * @param planId  plan ID
     * @param action  {@code approve} or {@code reject}
     * @param userId  caller user ID
     * @param isAdmin whether caller has ADMIN role
     * @param request decision payload
     * @return updated transition response
     */
    public WorkflowTransitionResponse decideDesign(String planId, String action, String userId,
                                                   boolean isAdmin, WorkflowDesignDecisionRequest request) {
        String normalizedAction = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        if (!"approve".equals(normalizedAction) && !"reject".equals(normalizedAction)) {
            throw new IllegalArgumentException("Unsupported design decision action: " + action);
        }
        OrchestrationPlan plan = requireAccessiblePlan(planId, userId, isAdmin);
        requireVersionAndState(plan, request == null ? null : request.expectedVersion(),
                WorkflowState.WAITING_DESIGN_APPROVAL);
        String comment = request == null ? null : blankToNull(request.comment());
        Instant now = deps.clock().instant();
        if ("reject".equals(normalizedAction)) {
            if (comment == null) {
                throw new IllegalArgumentException("comment is required when rejecting design");
            }
            plan.rejectDesign(comment, now);
        } else {
            plan.approveDesign(comment, now);
        }
        persistOptimistic(plan);
        boolean waitFlag = request != null && Boolean.TRUE.equals(request.waitForConflictLanes());
        publishStateChange(plan, Map.of("action", normalizedAction, "waitForConflictLanes", waitFlag));
        kickEngine(plan.getId());
        return toTransitionResponse(plan);
    }

    /**
     * Resumes a plan parked in {@link WorkflowState#NEEDS_INTERVENTION}.
     *
     * @param planId  plan ID
     * @param userId  caller user ID
     * @param isAdmin whether caller has ADMIN role
     * @param request resume payload
     * @return updated transition response
     */
    public WorkflowTransitionResponse resumeIntervention(String planId, String userId,
                                                         boolean isAdmin, WorkflowResumeRequest request) {
        OrchestrationPlan plan = requireAccessiblePlan(planId, userId, isAdmin);
        requireVersionAndState(plan, request == null ? null : request.expectedVersion(),
                WorkflowState.NEEDS_INTERVENTION);
        WorkflowState target = parseResumeTarget(request.targetState());
        boolean resetRetries = request.resetRetries() == null || request.resetRetries();
        plan.resumeFromIntervention(target, request.guidance(), resetRetries, deps.clock().instant());
        persistOptimistic(plan);
        publishStateChange(plan, Map.of("reason", "resumed", "resetRetries", resetRetries));
        kickEngine(plan.getId());
        return toTransitionResponse(plan);
    }

    /**
     * Completes or reworks a plan in {@link WorkflowState#READY_FOR_REVIEW} (OQ-1).
     *
     * @param planId  plan ID
     * @param userId  caller user ID
     * @param isAdmin whether caller has ADMIN role
     * @param request completion payload
     * @return completion response with optional merge results
     */
    public WorkflowCompleteResponse completePlan(String planId, String userId,
                                                 boolean isAdmin, WorkflowCompleteRequest request) {
        OrchestrationPlan plan = requireAccessiblePlan(planId, userId, isAdmin);
        requireVersionAndState(plan, request == null ? null : request.expectedVersion(),
                WorkflowState.READY_FOR_REVIEW);
        String mode = parseCompletionMode(request.mode());
        boolean releaseLane = request.releaseLane() == null || request.releaseLane();
        Instant now = deps.clock().instant();
        if ("REWORK".equals(mode)) {
            plan.requestRework(request.comment(), now);
            persistOptimistic(plan);
            publishStateChange(plan, Map.of("mode", "REWORK"));
            kickEngine(plan.getId());
            return new WorkflowCompleteResponse(plan.getId(), plan.getWorkflowState().name(), null);
        }
        List<WorkflowMergeResult> mergeResults = null;
        if ("MERGE_TO_BASE".equals(mode) && plan.getLaneId() != null) {
            mergeResults = executeLocalMergeToBase(plan.getLaneId(), userId, isAdmin);
        }
        plan.complete(request.comment(), now);
        persistOptimistic(plan);
        if (releaseLane && plan.getLaneId() != null) {
            deps.laneProvisioningPort().releaseLane(plan.getLaneId(), userId, isAdmin, false);
        }
        publishStateChange(plan, Map.of("mode", mode, "releaseLane", releaseLane));
        return new WorkflowCompleteResponse(plan.getId(), plan.getWorkflowState().name(), mergeResults);
    }

    /**
     * Cancels a non-terminal plan (defaults {@code releaseLane = false} to preserve worktrees).
     *
     * @param planId  plan ID
     * @param userId  caller user ID
     * @param isAdmin whether caller has ADMIN role
     * @param request optional cancel payload
     * @return outcome distinguishing HTTP 202 vs idempotent HTTP 200
     */
    public CancelOutcome cancelPlan(String planId, String userId, boolean isAdmin, WorkflowCancelRequest request) {
        OrchestrationPlan plan = requireAccessiblePlan(planId, userId, isAdmin);
        if (plan.getWorkflowState().isTerminal()) {
            return new CancelOutcome(toTransitionResponse(plan), false);
        }
        if (request != null && request.expectedVersion() != null
                && !Objects.equals(request.expectedVersion(), plan.getVersion())) {
            throw new WorkflowConflictException("Stale plan version: expected " + request.expectedVersion());
        }
        boolean releaseLane = request != null && Boolean.TRUE.equals(request.releaseLane());
        String reason = request == null ? null : request.reason();
        plan.cancel(reason, deps.clock().instant());
        persistOptimistic(plan);
        if (releaseLane && plan.getLaneId() != null) {
            deps.laneProvisioningPort().releaseLane(plan.getLaneId(), userId, isAdmin, isAdmin);
        }
        publishStateChange(plan, Map.of("reason", "cancelled", "releaseLane", releaseLane));
        return new CancelOutcome(toTransitionResponse(plan), true);
    }

    private List<WorkflowMergeResult> executeLocalMergeToBase(String laneId, String userId, boolean isAdmin) {
        List<LaneMergeToBaseResult> raw = deps.laneProvisioningPort().mergeLaneToBase(laneId, userId, isAdmin);
        List<WorkflowMergeResult> mapped = raw.stream()
                .map(r -> new WorkflowMergeResult(r.serviceId(), r.repoPath(), null,
                        r.baseBranch(), r.merged(), r.afterCommit(), r.conflict(), r.summary()))
                .toList();
        boolean allMerged = raw.stream().allMatch(LaneMergeToBaseResult::merged);
        if (!allMerged) {
            throw new WorkflowConflictException("MERGE_TO_BASE blocked by conflict or dirty repo", mapped);
        }
        return mapped;
    }

    private OrchestrationPlan requireAccessiblePlan(String planId, String userId, boolean isAdmin) {
        OrchestrationPlan plan = planRepository.findById(planId)
                .filter(p -> p.getExecutionEngine() == ExecutionEngineMode.STATE_MACHINE)
                .orElseThrow(() -> new WorkflowNotFoundException("Workflow plan not found: " + planId));
        if (!isAdmin && !plan.getOwnerUserId().equals(userId)) {
            throw new WorkflowNotFoundException("Workflow plan not found: " + planId);
        }
        return plan;
    }

    private void requireVersionAndState(OrchestrationPlan plan, Long expectedVersion, WorkflowState expectedState) {
        if (plan.getWorkflowState() != expectedState) {
            throw new WorkflowConflictException(
                    "Expected state " + expectedState + " but was " + plan.getWorkflowState());
        }
        if (expectedVersion == null || !Objects.equals(expectedVersion, plan.getVersion())) {
            throw new WorkflowConflictException(
                    "Stale plan version: expected " + expectedVersion + ", actual " + plan.getVersion());
        }
    }

    private void persistOptimistic(OrchestrationPlan plan) {
        try {
            planRepository.update(plan);
        } catch (IllegalStateException ex) {
            throw new WorkflowConflictException(ex.getMessage());
        }
    }

    private void publishStateChange(OrchestrationPlan plan, Map<String, Object> detail) {
        deps.eventPublisher().publish(plan.getId(), WorkflowEventPublisher.EVT_STATE_CHANGED,
                plan.getWorkflowState().name(), detail);
        WorkflowBucketCounts counts = queryService.countBuckets(plan.getOwnerUserId(), false, false);
        deps.eventPublisher().publish(plan.getId(), WorkflowEventPublisher.EVT_INBOX_SUMMARY_UPDATED,
                plan.getWorkflowState().name(), Map.of("counts", counts));
    }

    private void kickEngine(String planId) {
        if (engineTrigger != null) {
            engineTrigger.kick(planId);
        }
    }

    private void validateCreateRequest(WorkflowCreateRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        if (request.title() == null || request.title().isBlank()) {
            throw new IllegalArgumentException("title must not be blank");
        }
        if (request.title().trim().length() > OrchestrationPlan.MAX_TITLE_LENGTH) {
            throw new IllegalArgumentException("title exceeds max length " + OrchestrationPlan.MAX_TITLE_LENGTH);
        }
        if (request.requirementText() == null || request.requirementText().isBlank()) {
            throw new IllegalArgumentException("requirementText must not be blank");
        }
        if (request.requirementText().trim().length() > OrchestrationPlan.MAX_REQUIREMENT_LENGTH) {
            throw new IllegalArgumentException("requirementText exceeds max length");
        }
    }

    private String validateOptionalWorkspaceRoot(String workspaceRoot) {
        String trimmed = blankToNull(workspaceRoot);
        if (trimmed != null) {
            return deps.pathPolicy().requireExistingDirectory(trimmed);
        }
        return deps.pathPolicy().defaultWorkspaceRoot()
                .orElseThrow(() -> new IllegalArgumentException(
                        "No valid default workspace root configured; please specify workspaceRoot"));
    }

    private HitlPolicy parseHitlPolicy(String raw) {
        if (raw == null || raw.isBlank()) {
            return HitlPolicy.TIERED;
        }
        try {
            return HitlPolicy.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unsupported hitlPolicy: " + raw);
        }
    }

    private WorkflowState parseResumeTarget(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new WorkflowConflictException("targetState is required");
        }
        try {
            WorkflowState state = WorkflowState.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            if (!state.isResumeTarget()) {
                throw new WorkflowConflictException("Invalid resume target state: " + raw);
            }
            return state;
        } catch (IllegalArgumentException ex) {
            throw new WorkflowConflictException("Invalid resume target state: " + raw);
        }
    }

    private String parseCompletionMode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("mode is required");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!"KEEP_BRANCH".equals(upper) && !"MERGE_TO_BASE".equals(upper) && !"REWORK".equals(upper)) {
            throw new IllegalArgumentException("Unsupported completion mode: " + raw);
        }
        return upper;
    }

    private static WorkflowCreateResponse toCreateResponse(OrchestrationPlan plan) {
        return new WorkflowCreateResponse(plan.getId(), plan.getTitle(),
                plan.getWorkflowState().name(), plan.getHitlPolicy().name(),
                plan.getExecutionEngine().name(), plan.getCreatedAt().toEpochMilli());
    }

    private static WorkflowTransitionResponse toTransitionResponse(OrchestrationPlan plan) {
        return new WorkflowTransitionResponse(plan.getId(), plan.getWorkflowState().name(), plan.getVersion());
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    /** Create result distinguishing new creation (HTTP 201) from idempotent replay (HTTP 200).
     * @param response response DTO
     * @param created {@code true} when newly inserted
     * @author zhourui
     * @since 2026-12-20 */
    public record CreateOutcome(WorkflowCreateResponse response, boolean created) {
    }

    /** Cancel result distinguishing active cancellation (HTTP 202) from terminal idempotency (HTTP 200).
     * @param response response DTO
     * @param accepted {@code true} when transitioned to {@code CANCELLED}
     * @author zhourui
     * @since 2026-12-20 */
    public record CancelOutcome(WorkflowTransitionResponse response, boolean accepted) {
    }
}
