package com.example.agentweb.interfaces.orchestration;

import com.example.agentweb.app.orchestration.inbox.WorkflowConflictException;
import com.example.agentweb.app.orchestration.inbox.WorkflowFeatureDisabledException;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCancelRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowClarifyRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCompleteRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCompleteResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCreateRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCreateResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowDesignDecisionRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanDetail;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanListResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowResumeRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowTransitionResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxQueryService;
import com.example.agentweb.app.orchestration.inbox.WorkflowNotFoundException;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService.CancelOutcome;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService.CreateOutcome;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * REST endpoints for backend state-machine orchestration plans and four-bucket inbox views
 * ({@code contract-api-plan-*}).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@RestController
@RequestMapping(path = "/api/orchestration/plans", produces = MediaType.APPLICATION_JSON_VALUE)
public class WorkflowPlanController {

    private final WorkflowPlanAppService planAppService;
    private final WorkflowInboxQueryService queryService;
    private final UserContext userContext;

    /**
     * Constructs the workflow plan controller.
     *
     * @param planAppService write-side orchestration plan service
     * @param queryService   read-side inbox query service
     * @param userContext    authenticated user context
     */
    public WorkflowPlanController(WorkflowPlanAppService planAppService,
                                  WorkflowInboxQueryService queryService,
                                  UserContext userContext) {
        this.planAppService = planAppService;
        this.queryService = queryService;
        this.userContext = userContext;
    }

    /**
     * Creates a new {@code STATE_MACHINE} plan (201) or replays idempotently (200).
     *
     * @param request create payload
     * @return created/existing summary
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<WorkflowCreateResponse> create(@RequestBody WorkflowCreateRequest request) {
        LoginUser user = requireAuthenticated();
        CreateOutcome outcome = planAppService.createPlan(user.getUserId(), request);
        HttpStatus status = outcome.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(outcome.response());
    }

    /**
     * Lists inbox bucket counts and plan summaries scoped to owner (or all for ADMIN).
     *
     * @param bucket bucket filter
     * @param limit  max rows (1..200)
     * @param scope  {@code mine} or {@code all}
     * @return counts and filtered items
     */
    @GetMapping
    public WorkflowPlanListResponse list(
            @RequestParam(value = "bucket", defaultValue = "ALL") String bucket,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "scope", defaultValue = "mine") String scope) {
        LoginUser user = requireAuthenticated();
        return queryService.listPlans(user.getUserId(), user.isAdmin(), bucket, limit, scope);
    }

    /**
     * Returns full detail view for a plan (404 when missing or non-owner).
     *
     * @param planId plan ID
     * @return detail view
     */
    @GetMapping("/{planId}")
    public WorkflowPlanDetail detail(@PathVariable("planId") String planId) {
        LoginUser user = requireAuthenticated();
        return queryService.getPlanDetail(planId, user.getUserId(), user.isAdmin())
                .orElseThrow(() -> new WorkflowNotFoundException("Workflow plan not found: " + planId));
    }

    /**
     * Submits clarification answers for a waiting plan.
     *
     * @param planId  plan ID
     * @param request clarification submission
     * @return updated state and version
     */
    @PostMapping(path = "/{planId}/clarifications", consumes = MediaType.APPLICATION_JSON_VALUE)
    public WorkflowTransitionResponse clarify(@PathVariable("planId") String planId,
                                              @RequestBody WorkflowClarifyRequest request) {
        LoginUser user = requireAuthenticated();
        return planAppService.submitClarification(planId, user.getUserId(), user.isAdmin(), request);
    }

    /**
     * Approves or rejects a design awaiting approval.
     *
     * @param planId  plan ID
     * @param action  {@code approve} or {@code reject}
     * @param request decision payload
     * @return updated state and version
     */
    @PostMapping(path = "/{planId}/design/{action}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public WorkflowTransitionResponse decideDesign(@PathVariable("planId") String planId,
                                                   @PathVariable("action") String action,
                                                   @RequestBody WorkflowDesignDecisionRequest request) {
        LoginUser user = requireAuthenticated();
        return planAppService.decideDesign(planId, action, user.getUserId(), user.isAdmin(), request);
    }

    /**
     * Resumes a plan parked in {@code NEEDS_INTERVENTION}.
     *
     * @param planId  plan ID
     * @param request resume payload
     * @return updated state and version
     */
    @PostMapping(path = "/{planId}/interventions/resume", consumes = MediaType.APPLICATION_JSON_VALUE)
    public WorkflowTransitionResponse resume(@PathVariable("planId") String planId,
                                             @RequestBody WorkflowResumeRequest request) {
        LoginUser user = requireAuthenticated();
        return planAppService.resumeIntervention(planId, user.getUserId(), user.isAdmin(), request);
    }

    /**
     * Accepts ({@code KEEP_BRANCH}/{@code MERGE_TO_BASE}) or reworks ({@code REWORK}) a reviewed plan.
     *
     * @param planId  plan ID
     * @param request completion payload
     * @return completion response
     */
    @PostMapping(path = "/{planId}/complete", consumes = MediaType.APPLICATION_JSON_VALUE)
    public WorkflowCompleteResponse complete(@PathVariable("planId") String planId,
                                             @RequestBody WorkflowCompleteRequest request) {
        LoginUser user = requireAuthenticated();
        return planAppService.completePlan(planId, user.getUserId(), user.isAdmin(), request);
    }

    /**
     * Cancels a plan (202 when cancelled, 200 idempotently when already terminal).
     *
     * @param planId  plan ID
     * @param request optional cancel payload
     * @return updated state and version
     */
    @PostMapping("/{planId}/cancel")
    public ResponseEntity<WorkflowTransitionResponse> cancel(
            @PathVariable("planId") String planId,
            @RequestBody(required = false) WorkflowCancelRequest request) {
        LoginUser user = requireAuthenticated();
        CancelOutcome outcome = planAppService.cancelPlan(planId, user.getUserId(), user.isAdmin(), request);
        HttpStatus status = outcome.accepted() ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return ResponseEntity.status(status).body(outcome.response());
    }

    /**
     * Maps missing/unauthorized plans to HTTP 404.
     *
     * @param ex exception
     * @return 404 JSON body
     */
    @ExceptionHandler(WorkflowNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(WorkflowNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", ex.getMessage()));
    }

    /**
     * Maps stale version, illegal state, or merge conflicts to HTTP 409.
     *
     * @param ex exception
     * @return 409 JSON body (including {@code mergeResults} when available)
     */
    @ExceptionHandler(WorkflowConflictException.class)
    public ResponseEntity<Map<String, Object>> handleConflict(WorkflowConflictException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", ex.getMessage());
        if (!ex.getMergeResults().isEmpty()) {
            body.put("mergeResults", ex.getMergeResults());
        }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /**
     * Maps disabled state-machine feature flag to HTTP 503.
     *
     * @param ex exception
     * @return 503 JSON body
     */
    @ExceptionHandler(WorkflowFeatureDisabledException.class)
    public ResponseEntity<Map<String, String>> handleDisabled(WorkflowFeatureDisabledException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", ex.getMessage()));
    }

    private LoginUser requireAuthenticated() {
        return userContext.currentUser()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"));
    }
}
