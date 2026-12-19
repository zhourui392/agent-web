package com.example.agentweb.app.chatrun;

import com.example.agentweb.app.runtime.port.ChatRunRuntimeHandleStore;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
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
    private ObjectProvider<ChatRunOrchestrationHook> orchestrationHookProvider;

    public ChatRunTerminalFinalizer(
            ChatRunRuntimeHandleStore handleStore,
            ChatRunEventAppender eventAppender) {
        this.handleStore = handleStore;
        this.eventAppender = eventAppender;
    }

    /**
     * Optional orchestration hook setter for direct unit test injection.
     *
     * @param orchestrationHook orchestration lifecycle hook, may be {@code null}
     */
    public void setOrchestrationHook(ChatRunOrchestrationHook orchestrationHook) {
        this.orchestrationHook = orchestrationHook;
    }

    /**
     * Lazily resolves the orchestration hook to avoid startup circular references
     * between {@code ChatRunLifecycleService} and {@code OrchestrationAppService}.
     *
     * @param provider Spring object provider for {@link ChatRunOrchestrationHook}
     */
    @Autowired
    void setOrchestrationHookProvider(ObjectProvider<ChatRunOrchestrationHook> provider) {
        this.orchestrationHookProvider = provider;
    }

    public void finalizeFirstTerminal(ChatRun run, Instant terminalAt) {
        if (run == null || terminalAt == null) {
            throw new IllegalArgumentException(
                    "chat run and terminal time must not be null");
        }
        run.requireTerminal();
        handleStore.delete(run.getId());
        ChatRunOrchestrationHook hook = resolveOrchestrationHook();
        if (hook != null) {
            hook.onParentTerminal(run.getId().getValue());
        }
        eventAppender.appendToExistingRun(run, Collections.singletonList(
                new ChatRunEventDraft("terminal", terminalPayload(run))), terminalAt);
    }

    private ChatRunOrchestrationHook resolveOrchestrationHook() {
        if (orchestrationHook != null) {
            return orchestrationHook;
        }
        return orchestrationHookProvider == null ? null : orchestrationHookProvider.getIfAvailable();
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
