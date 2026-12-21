package com.example.agentweb.interfaces.orchestration;

import com.example.agentweb.app.orchestration.inbox.WorkflowEventHub;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxQueryService;
import com.example.agentweb.app.orchestration.inbox.WorkflowNotFoundException;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import com.example.agentweb.domain.orchestration.WorkflowPlanEvent;
import jakarta.annotation.PreDestroy;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Resumable SSE endpoints for individual workflow plans and per-user inbox streams
 * ({@code contract-api-plan-stream}).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@RestController
@RequestMapping("/api/orchestration")
public class WorkflowSseController {

    private static final long HEARTBEAT_SECONDS = 15L;

    private final WorkflowEventHub eventHub;
    private final WorkflowInboxQueryService queryService;
    private final UserContext userContext;
    private final ScheduledExecutorService heartbeatExecutor = createHeartbeatExecutor();

    private static ScheduledExecutorService createHeartbeatExecutor() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, r -> {
            Thread thread = new Thread(r, "workflow-sse-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    /**
     * Constructs the SSE controller.
     *
     * @param eventHub     event hub handling replay and subscriptions
     * @param queryService inbox query service enforcing owner isolation
     * @param userContext  authenticated user context
     */
    public WorkflowSseController(WorkflowEventHub eventHub,
                                 WorkflowInboxQueryService queryService,
                                 UserContext userContext) {
        this.eventHub = eventHub;
        this.queryService = queryService;
        this.userContext = userContext;
    }

    /**
     * Streams events for a single plan, replaying {@code seq > Last-Event-ID} first.
     *
     * @param planId          target plan ID
     * @param lastEventHeader optional {@code Last-Event-ID} header
     * @param afterParam      optional {@code after} query cursor
     * @param lastEventParam  optional {@code lastEventId} query cursor
     * @return live SSE emitter
     */
    @GetMapping(path = "/plans/{planId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamPlan(
            @PathVariable("planId") String planId,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventHeader,
            @RequestParam(value = "after", required = false) String afterParam,
            @RequestParam(value = "lastEventId", required = false) String lastEventParam) {
        LoginUser user = requireAuthenticated();
        if (!queryService.canAccessPlan(planId, user.getUserId(), user.isAdmin())) {
            throw new WorkflowNotFoundException("Workflow plan not found: " + planId);
        }
        long cursor = parseCursor(lastEventHeader, afterParam, lastEventParam);
        SseEmitter emitter = new SseEmitter(0L);
        AutoCloseable subscription = eventHub.subscribePlan(planId, evt -> sendSafely(emitter, evt));
        ScheduledFuture<?> heartbeat = scheduleHeartbeat(emitter);
        registerCleanup(emitter, subscription, heartbeat);
        replayBacklog(emitter, planId, cursor);
        return emitter;
    }

    /**
     * Streams inbox events scoped exclusively to the authenticated user.
     *
     * @return live SSE emitter
     */
    @GetMapping(path = "/inbox/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamInbox() {
        LoginUser user = requireAuthenticated();
        SseEmitter emitter = new SseEmitter(0L);
        AutoCloseable subscription = eventHub.subscribeUserInbox(user.getUserId(), evt -> sendSafely(emitter, evt));
        ScheduledFuture<?> heartbeat = scheduleHeartbeat(emitter);
        registerCleanup(emitter, subscription, heartbeat);
        return emitter;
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
     * Stops the internal heartbeat scheduler on shutdown.
     */
    @PreDestroy
    public void shutdown() {
        heartbeatExecutor.shutdownNow();
    }

    private void replayBacklog(SseEmitter emitter, String planId, long cursor) {
        List<WorkflowPlanEvent> backlog = eventHub.replayPlanEvents(planId, cursor);
        for (WorkflowPlanEvent event : backlog) {
            sendSafely(emitter, event);
        }
    }

    private void sendSafely(SseEmitter emitter, WorkflowPlanEvent event) {
        try {
            emitter.send(SseEmitter.event()
                    .id(String.valueOf(event.seq()))
                    .name(event.eventType())
                    .data(eventHub.formatSseData(event)));
        } catch (IOException | IllegalStateException ex) {
            emitter.complete();
        }
    }

    private ScheduledFuture<?> scheduleHeartbeat(SseEmitter emitter) {
        return heartbeatExecutor.scheduleAtFixedRate(() -> {
            try {
                emitter.send(SseEmitter.event().comment("heartbeat"));
            } catch (IOException | IllegalStateException ex) {
                emitter.complete();
            }
        }, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
    }

    private void registerCleanup(SseEmitter emitter, AutoCloseable subscription, ScheduledFuture<?> heartbeat) {
        Runnable cleanup = () -> {
            heartbeat.cancel(false);
            try {
                subscription.close();
            } catch (Exception ignored) {
                // Best-effort unsubscription.
            }
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(ignored -> cleanup.run());
    }

    private long parseCursor(String header, String afterParam, String lastEventParam) {
        String raw = firstNonBlank(header, afterParam, lastEventParam);
        if (raw == null) {
            return 0L;
        }
        try {
            return Math.max(0L, Long.parseLong(raw));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    private LoginUser requireAuthenticated() {
        return userContext.currentUser()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"));
    }
}
