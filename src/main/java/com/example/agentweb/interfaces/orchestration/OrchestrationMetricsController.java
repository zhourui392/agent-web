package com.example.agentweb.interfaces.orchestration;

import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.Filter;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.OrchestrationMetricsOverview;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Set;

/**
 * Admin-only REST endpoint exposing orchestration observability metrics and
 * multi-runtime performance comparisons (Codex vs Antigravity).
 *
 * <p>Mounted under {@code /api/metrics/orchestration} so {@code AdminAuthFilter}
 * protects it automatically; also enforces {@link UserContext} admin checks for
 * defense-in-depth.</p>
 *
 * @author zhourui
 * @since 2026-12-20
 */
@RestController
@RequestMapping(path = "/api/metrics/orchestration", produces = MediaType.APPLICATION_JSON_VALUE)
public class OrchestrationMetricsController {

    private static final int MIN_DAYS = 1;
    private static final int MAX_DAYS = 365;
    private static final Set<String> ALLOWED_AGENT_TYPES = Set.of("CODEX", "ANTIGRAVITY");
    private static final Set<String> ALLOWED_WORKSPACE_MODES = Set.of("READ_ONLY", "ISOLATED_WRITE");

    private final OrchestrationMetricsQueryService queryService;
    private final UserContext userContext;

    /**
     * Constructs the orchestration metrics controller.
     *
     * @param queryService read-side metrics query service
     * @param userContext  authenticated user context
     */
    public OrchestrationMetricsController(OrchestrationMetricsQueryService queryService,
                                          UserContext userContext) {
        this.queryService = queryService;
        this.userContext = userContext;
    }

    /**
     * Returns aggregated orchestration metrics matching optional query filters.
     *
     * @param days          optional trailing day window (clamped to 1..365 when supplied)
     * @param createdAfter  optional inclusive start timestamp (epoch millis)
     * @param createdBefore optional exclusive end timestamp (epoch millis)
     * @param workspaceMode optional workspace mode filter ({@code READ_ONLY} or {@code ISOLATED_WRITE})
     * @param agentType     optional runtime filter ({@code CODEX} or {@code ANTIGRAVITY})
     * @return aggregated metrics overview
     */
    @GetMapping("/overview")
    public OrchestrationMetricsOverview overview(
            @RequestParam(value = "days", required = false) Integer days,
            @RequestParam(value = "createdAfter", required = false) Long createdAfter,
            @RequestParam(value = "createdBefore", required = false) Long createdBefore,
            @RequestParam(value = "workspaceMode", required = false) String workspaceMode,
            @RequestParam(value = "agentType", required = false) String agentType) {
        requireAdministrator();
        Long lower = resolveLowerBound(days, createdAfter);
        if (lower != null && createdBefore != null && lower >= createdBefore) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "createdAfter must be less than createdBefore");
        }
        String normalizedWorkspace = validateEnumParam(workspaceMode, ALLOWED_WORKSPACE_MODES, "workspaceMode");
        String normalizedAgentType = validateEnumParam(agentType, ALLOWED_AGENT_TYPES, "agentType");
        return queryService.overview(new Filter(lower, createdBefore, normalizedWorkspace, normalizedAgentType));
    }

    private Long resolveLowerBound(Integer days, Long createdAfter) {
        if (createdAfter != null) {
            return createdAfter;
        }
        if (days == null) {
            return null;
        }
        int clamped = Math.min(Math.max(days, MIN_DAYS), MAX_DAYS);
        return Instant.now().minus(clamped, ChronoUnit.DAYS).toEpochMilli();
    }

    private String validateEnumParam(String raw, Set<String> allowed, String paramName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Invalid " + paramName + ": " + raw);
        }
        return normalized;
    }

    private LoginUser requireAdministrator() {
        LoginUser user = userContext.currentUser()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Authentication required"));
        if (!user.isAdmin()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Administrator access required");
        }
        return user;
    }
}
