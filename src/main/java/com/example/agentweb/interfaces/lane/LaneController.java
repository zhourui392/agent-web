package com.example.agentweb.interfaces.lane;

import com.example.agentweb.app.lane.LaneModels.LaneWorkspaceView;
import com.example.agentweb.app.lane.LaneProvisioningPort;
import com.example.agentweb.app.lane.LaneQueryService;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import com.example.agentweb.domain.lane.LaneConflictException;
import com.example.agentweb.domain.lane.LaneForbiddenException;
import com.example.agentweb.domain.lane.LaneNotFoundException;
import com.example.agentweb.domain.lane.LaneWorkspace;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * REST endpoints for listing active Lanes and releasing them under owner/ADMIN isolation.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@RestController
@RequestMapping(path = "/api/orchestration/lanes", produces = MediaType.APPLICATION_JSON_VALUE)
public class LaneController {

    private final LaneQueryService queryService;
    private final LaneProvisioningPort provisioningPort;
    private final UserContext userContext;

    /**
     * Constructs the lane controller.
     *
     * @param queryService     read-side query service
     * @param provisioningPort lane lifecycle port
     * @param userContext      authenticated user context
     */
    public LaneController(LaneQueryService queryService,
                          LaneProvisioningPort provisioningPort,
                          UserContext userContext) {
        this.queryService = queryService;
        this.provisioningPort = provisioningPort;
        this.userContext = userContext;
    }

    /**
     * Lists active lanes visible to the current user (ADMIN sees all, users see own lanes only).
     *
     * @return active lane views
     */
    @GetMapping
    public List<LaneWorkspaceView> list() {
        LoginUser user = requireAuthenticated();
        return queryService.listActiveLanes(user.getUserId(), user.isAdmin());
    }

    /**
     * Releases a lane's worktrees and frees its slot (preserving integration branches).
     *
     * @param laneId target lane ID
     * @param body   optional body carrying {@code force} (ADMIN only)
     * @return updated lane view
     */
    @PostMapping("/{laneId}/release")
    public LaneWorkspaceView release(@PathVariable("laneId") String laneId,
                                     @RequestBody(required = false) ReleaseLaneRequest body) {
        LoginUser user = requireAuthenticated();
        boolean force = body != null && Boolean.TRUE.equals(body.force());
        LaneWorkspace released = provisioningPort.releaseLane(
                laneId, user.getUserId(), user.isAdmin(), force);
        return LaneWorkspaceView.from(released);
    }

    /**
     * Maps missing or unauthorized lane lookups to HTTP 404.
     *
     * @param ex exception
     * @return 404 JSON body
     */
    @ExceptionHandler(LaneNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(LaneNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", ex.getMessage()));
    }

    /**
     * Maps forbidden lane actions (e.g. non-admin force release) to HTTP 403.
     *
     * @param ex exception
     * @return 403 JSON body
     */
    @ExceptionHandler(LaneForbiddenException.class)
    public ResponseEntity<Map<String, String>> handleForbidden(LaneForbiddenException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", ex.getMessage()));
    }

    /**
     * Maps lane state conflicts to HTTP 409.
     *
     * @param ex exception
     * @return 409 JSON body
     */
    @ExceptionHandler(LaneConflictException.class)
    public ResponseEntity<Map<String, String>> handleConflict(LaneConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", ex.getMessage()));
    }

    private LoginUser requireAuthenticated() {
        return userContext.currentUser()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"));
    }

    /**
     * Optional request payload for releasing a lane.
     *
     * @param force allow forcing release of non-ACTIVE/dirty lane (ADMIN only)
     * @author zhourui
     * @since 2026-12-20
     */
    public record ReleaseLaneRequest(Boolean force) {
    }
}
