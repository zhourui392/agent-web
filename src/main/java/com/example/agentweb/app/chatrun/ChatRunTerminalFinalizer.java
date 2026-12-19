package com.example.agentweb.app.chatrun;

import com.example.agentweb.app.runtime.port.ChatRunRuntimeHandleStore;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 原子编排 ChatRun 首次终态的 RuntimeHandle 删除与 terminal event。
 *
 * @author alex
 * @since 2026-08-01
 */
@Component
public final class ChatRunTerminalFinalizer {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ChatRunRuntimeHandleStore handleStore;
    private final ChatRunEventAppender eventAppender;
    private ChatRunOrchestrationHook orchestrationHook;

    public ChatRunTerminalFinalizer(
            ChatRunRuntimeHandleStore handleStore,
            ChatRunEventAppender eventAppender) {
        this.handleStore = handleStore;
        this.eventAppender = eventAppender;
    }

    /**
     * Optional orchestration hook notified when a run enters a terminal state.
     *
     * @param orchestrationHook orchestration lifecycle hook, may be {@code null}
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOrchestrationHook(ChatRunOrchestrationHook orchestrationHook) {
        this.orchestrationHook = orchestrationHook;
    }

    public void finalizeFirstTerminal(ChatRun run, Instant terminalAt) {
        if (run == null || terminalAt == null) {
            throw new IllegalArgumentException(
                    "chat run and terminal time must not be null");
        }
        run.requireTerminal();
        handleStore.delete(run.getId());
        if (orchestrationHook != null) {
            orchestrationHook.onParentTerminal(run.getId().getValue());
        }
        eventAppender.appendToExistingRun(run, Collections.singletonList(
                new ChatRunEventDraft("terminal", terminalPayload(run))), terminalAt);
    }

    private String terminalPayload(ChatRun run) {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("status", run.getStatus().name());
        payload.put("exitCode", run.getExitCode());
        payload.put("failureCode", run.getFailureCode());
        payload.put("errorMessage", run.getErrorMessage());
        payload.put("publicMessage", run.getErrorMessage());
        payload.put("assistantMessageId", run.getAssistantMessageId());
        try {
            return MAPPER.writeValueAsString(payload);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException(
                    "could not serialize chat run terminal event", failure);
        }
    }
}
