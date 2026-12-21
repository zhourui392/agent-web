package com.example.agentweb.app.orchestration.inbox;

import com.example.agentweb.app.orchestration.workflow.WorkflowEventPublisher;
import com.example.agentweb.domain.orchestration.OrchestrationPlanEventRepository;
import com.example.agentweb.domain.orchestration.WorkflowPlanEvent;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Routes persisted workflow events to per-plan and per-user inbox SSE subscribers
 * and serves {@code Last-Event-ID} replay queries from {@link OrchestrationPlanEventRepository}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowEventHub {

    private static final Logger LOG = LoggerFactory.getLogger(WorkflowEventHub.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final int DEFAULT_REPLAY_LIMIT = 500;

    private final OrchestrationPlanEventRepository eventRepository;
    private final WorkflowInboxQueryService queryService;
    private final ConcurrentHashMap<String, List<Consumer<WorkflowPlanEvent>>> planSubscribers =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<Consumer<WorkflowPlanEvent>>> userSubscribers =
            new ConcurrentHashMap<>();

    /**
     * Constructs the event hub and subscribes to {@link WorkflowEventPublisher}.
     *
     * @param eventRepository append-only event repository
     * @param queryService    query service resolving plan owners
     * @param eventPublisher  upstream publisher emitting committed events
     */
    public WorkflowEventHub(OrchestrationPlanEventRepository eventRepository,
                            WorkflowInboxQueryService queryService,
                            WorkflowEventPublisher eventPublisher) {
        this.eventRepository = Objects.requireNonNull(eventRepository, "eventRepository");
        this.queryService = Objects.requireNonNull(queryService, "queryService");
        if (eventPublisher != null) {
            eventPublisher.subscribe(this::onEvent);
        }
    }

    /**
     * Loads persisted events strictly after {@code afterSeq} for {@code Last-Event-ID} replay.
     *
     * @param planId   plan ID
     * @param afterSeq exclusive event sequence cursor
     * @return ordered event slice
     */
    public List<WorkflowPlanEvent> replayPlanEvents(String planId, long afterSeq) {
        return eventRepository.findAfterSeq(planId, Math.max(0L, afterSeq), DEFAULT_REPLAY_LIMIT);
    }

    /**
     * Subscribes to live events for a single plan.
     *
     * @param planId   plan ID
     * @param listener event consumer
     * @return closeable handle removing the subscriber
     */
    public AutoCloseable subscribePlan(String planId, Consumer<WorkflowPlanEvent> listener) {
        Objects.requireNonNull(planId, "planId");
        Objects.requireNonNull(listener, "listener");
        List<Consumer<WorkflowPlanEvent>> list =
                planSubscribers.computeIfAbsent(planId, ignored -> new CopyOnWriteArrayList<>());
        list.add(listener);
        return () -> list.remove(listener);
    }

    /**
     * Subscribes to live inbox events belonging to a specific user.
     *
     * @param userId   owner user ID
     * @param listener event consumer
     * @return closeable handle removing the subscriber
     */
    public AutoCloseable subscribeUserInbox(String userId, Consumer<WorkflowPlanEvent> listener) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(listener, "listener");
        List<Consumer<WorkflowPlanEvent>> list =
                userSubscribers.computeIfAbsent(userId, ignored -> new CopyOnWriteArrayList<>());
        list.add(listener);
        return () -> list.remove(listener);
    }

    /**
     * Formats a {@link WorkflowPlanEvent} into the JSON envelope expected by frontend SSE parsers.
     *
     * @param event persisted event
     * @return JSON string containing {@code planId}, {@code seq}, {@code workflowState}, {@code timestamp}, and {@code detail}
     */
    public String formatSseData(WorkflowPlanEvent event) {
        Map<String, Object> parsed = parsePayload(event.payloadJson());
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("planId", event.planId());
        envelope.put("seq", event.seq());
        envelope.put("workflowState", parsed.get("workflowState"));
        Object ts = parsed.get("timestamp");
        envelope.put("timestamp", ts != null ? ts : event.createdAt().toEpochMilli());
        Object detail = parsed.get("detail");
        envelope.put("detail", detail instanceof Map<?, ?> ? detail : Map.of());
        try {
            return MAPPER.writeValueAsString(envelope);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to serialize SSE event envelope", ex);
        }
    }

    /**
     * Dispatches an event to matching plan subscribers and the owning user's inbox subscribers.
     *
     * @param event committed workflow event
     */
    public void onEvent(WorkflowPlanEvent event) {
        if (event == null) {
            return;
        }
        notifyList(planSubscribers.get(event.planId()), event);
        if (userSubscribers.isEmpty()) {
            return;
        }
        queryService.findPlanOwner(event.planId())
                .ifPresent(ownerId -> notifyList(userSubscribers.get(ownerId), event));
    }

    private void notifyList(List<Consumer<WorkflowPlanEvent>> listeners, WorkflowPlanEvent event) {
        if (listeners == null || listeners.isEmpty()) {
            return;
        }
        for (Consumer<WorkflowPlanEvent> listener : listeners) {
            try {
                listener.accept(event);
            } catch (RuntimeException ex) {
                LOG.warn("workflow-sse-dispatch-failed planId={} type={} reason={}",
                        event.planId(), event.eventType(), ex.getMessage());
            }
        }
    }

    private Map<String, Object> parsePayload(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> map = MAPPER.readValue(json, MAP_TYPE);
            return map == null ? Map.of() : map;
        } catch (IOException ex) {
            return Map.of();
        }
    }
}
