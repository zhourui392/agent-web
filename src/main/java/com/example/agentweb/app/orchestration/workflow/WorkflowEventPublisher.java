package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.domain.orchestration.OrchestrationPlanEventRepository;
import com.example.agentweb.domain.orchestration.WorkflowPlanEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Persists workflow events to {@link OrchestrationPlanEventRepository} and broadcasts
 * them to registered SSE listeners strictly after transaction commit (R11, R12).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowEventPublisher {

    /** State transition event. */
    public static final String EVT_STATE_CHANGED = "workflow_state_changed";
    /** Clarification request event. */
    public static final String EVT_CLARIFICATION_REQUESTED = "workflow_clarification_requested";
    /** Design ready for approval/proceed event. */
    public static final String EVT_DESIGN_READY = "workflow_design_ready";
    /** Lane provisioned event. */
    public static final String EVT_LANE_PROVISIONED = "workflow_lane_provisioned";
    /** Task unit progress/outcome event. */
    public static final String EVT_UNIT_UPDATED = "workflow_unit_updated";
    /** Tiered verification command event. */
    public static final String EVT_VERIFICATION_UPDATED = "workflow_verification_updated";
    /** Final report ready event. */
    public static final String EVT_REPORT_READY = "workflow_report_ready";
    /** Inbox summary counts updated event. */
    public static final String EVT_INBOX_SUMMARY_UPDATED = "inbox_summary_updated";

    private static final Logger LOG = LoggerFactory.getLogger(WorkflowEventPublisher.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OrchestrationPlanEventRepository eventRepository;
    private final Clock clock;
    private final List<Consumer<WorkflowPlanEvent>> listeners = new CopyOnWriteArrayList<>();

    /**
     * Constructs the workflow event publisher.
     *
     * @param eventRepository append-only event repository
     * @param clock           wall clock
     */
    public WorkflowEventPublisher(OrchestrationPlanEventRepository eventRepository, Clock clock) {
        this.eventRepository = Objects.requireNonNull(eventRepository, "eventRepository");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Appends a structured event and notifies listeners after commit.
     *
     * @param planId        owning plan ID
     * @param eventType     one of the 8 {@code workflow_*}/{@code inbox_*} event names
     * @param workflowState current workflow state name
     * @param detail        event-specific fields
     * @return persisted event with assigned monotonic {@code seq}
     */
    public WorkflowPlanEvent publish(String planId, String eventType, String workflowState,
                                     Map<String, Object> detail) {
        Instant now = clock.instant();
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("planId", planId);
        envelope.put("workflowState", workflowState);
        envelope.put("timestamp", now.toEpochMilli());
        envelope.put("detail", detail == null ? Map.of() : detail);
        String json = toJson(envelope);
        WorkflowPlanEvent event = eventRepository.append(planId, eventType, json, now);
        broadcastAfterCommit(event);
        return event;
    }

    /**
     * Registers an in-memory SSE event subscriber.
     *
     * @param listener consumer receiving committed events
     * @return auto-closeable unregistration handle
     */
    public AutoCloseable subscribe(Consumer<WorkflowPlanEvent> listener) {
        Objects.requireNonNull(listener, "listener");
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    private void broadcastAfterCommit(WorkflowPlanEvent event) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(event);
                }
            });
            return;
        }
        dispatch(event);
    }

    private void dispatch(WorkflowPlanEvent event) {
        for (Consumer<WorkflowPlanEvent> listener : listeners) {
            try {
                listener.accept(event);
            } catch (RuntimeException ex) {
                LOG.warn("workflow-event-listener-failed planId={} type={} reason={}",
                        event.planId(), event.eventType(), ex.getMessage());
            }
        }
    }

    private static String toJson(Map<String, Object> payload) {
        try {
            return MAPPER.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize workflow event payload", ex);
        }
    }
}
