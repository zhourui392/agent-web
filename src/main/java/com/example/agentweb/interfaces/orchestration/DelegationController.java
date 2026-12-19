package com.example.agentweb.interfaces.orchestration;

import com.example.agentweb.app.orchestration.DelegationQueryService;
import com.example.agentweb.app.orchestration.OrchestrationAppService;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.DelegationView;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.DelegationWorktreeActionView;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.SessionRunDelegationsView;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * User-facing REST endpoints for listing dynamic delegations, stopping a single
 * delegation, and manually integrating or cleaning up its isolated worktree.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@RestController
@RequestMapping(path = "/api/chat", produces = MediaType.APPLICATION_JSON_VALUE)
public class DelegationController {

    private final OrchestrationAppService appService;
    private final DelegationQueryService queryService;

    /**
     * Constructs the delegation controller.
     *
     * @param appService   orchestration application service
     * @param queryService read-side delegation query service
     */
    public DelegationController(OrchestrationAppService appService,
                                DelegationQueryService queryService) {
        this.appService = appService;
        this.queryService = queryService;
    }

    /**
     * Lists all dynamic delegations belonging to a parent {@code ChatRun}.
     *
     * @param runId parent ChatRun ID
     * @return delegation list
     */
    @GetMapping("/runs/{runId}/delegations")
    public List<DelegationView> list(@PathVariable("runId") String runId) {
        return appService.listDelegationsForUser(runId);
    }

    /**
     * Lists dynamic delegations grouped by run for a chat session so refreshes
     * and history views can restore collaboration cards.
     *
     * @param sessionId chat session ID
     * @return grouped delegation views per run
     */
    @GetMapping("/session/{sessionId}/delegations")
    public List<SessionRunDelegationsView> listBySession(@PathVariable("sessionId") String sessionId) {
        return queryService.listBySession(sessionId);
    }

    /**
     * Stops one running delegation without cancelling the parent run.
     *
     * @param runId        parent ChatRun ID
     * @param delegationId delegation ID
     * @return updated delegation view with HTTP 202
     */
    @PostMapping("/runs/{runId}/delegations/{delegationId}/stop")
    public ResponseEntity<DelegationView> stop(@PathVariable("runId") String runId,
                                               @PathVariable("delegationId") String delegationId) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(appService.stopDelegationForUser(runId, delegationId));
    }

    /**
     * Manually triggers {@code integrate} or {@code cleanup} on a delegation worktree.
     *
     * @param runId        parent ChatRun ID
     * @param delegationId delegation ID
     * @param action       action name ({@code integrate} or {@code cleanup})
     * @param body         optional request body containing {@code strategy}
     * @return action outcome view
     */
    @PostMapping("/runs/{runId}/delegations/{delegationId}/worktree/{action}")
    public ResponseEntity<?> worktreeAction(@PathVariable("runId") String runId,
                                            @PathVariable("delegationId") String delegationId,
                                            @PathVariable("action") String action,
                                            @RequestBody(required = false) WorktreeActionRequest body) {
        String strategy = body == null ? null : body.strategy();
        if ("integrate".equals(action)) {
            DelegationWorktreeActionView result =
                    appService.integrateDelegationForUser(runId, delegationId, strategy);
            return ResponseEntity.ok(result);
        }
        if ("cleanup".equals(action)) {
            DelegationWorktreeActionView result =
                    appService.cleanupDelegationWorktreeForUser(runId, delegationId);
            return ResponseEntity.ok(result);
        }
        return ResponseEntity.badRequest()
                .body(Map.of("error", "Unsupported worktree action: " + action));
    }

    /**
     * Optional request body for manual delegation worktree actions.
     *
     * @param strategy optional merge strategy ({@code MERGE_NO_FF} or {@code SQUASH_COMMIT})
     * @since 2026-12-19
     */
    public record WorktreeActionRequest(String strategy) {
    }
}
