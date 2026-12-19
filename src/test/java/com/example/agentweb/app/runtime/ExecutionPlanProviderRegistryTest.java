package com.example.agentweb.app.runtime;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunNotFoundException;
import com.example.agentweb.domain.chatrun.ExecutionContextReference;
import com.example.agentweb.domain.chatrun.RunOrigin;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

/**
 * @author alex
 * @since 2026-08-01
 */
class ExecutionPlanProviderRegistryTest {

    private static final Instant NOW = Instant.parse("2026-08-01T00:00:00Z");

    @Test
    void preparesOrdinaryChatAndRejectsHistoricalOrigin() {
        AgentExecutionPlan chatPlan = mock(AgentExecutionPlan.class);
        ExecutionPlanProviderRegistry registry = new ExecutionPlanProviderRegistry(
                List.of(provider(RunOrigin.CHAT, chatPlan)));

        assertSame(chatPlan, registry.prepare(chatRun()));
        assertThrows(ChatRunNotFoundException.class, () -> registry.prepare(workbenchRun()));
    }

    @Test
    void requiresExactlyOneChatPlanProvider() {
        ExecutionPlanProvider chatProvider = provider(
                RunOrigin.CHAT, mock(AgentExecutionPlan.class));

        assertThrows(IllegalStateException.class,
                () -> new ExecutionPlanProviderRegistry(List.of()));
        assertThrows(IllegalStateException.class,
                () -> new ExecutionPlanProviderRegistry(List.of(chatProvider, chatProvider)));
        assertThrows(IllegalStateException.class, () -> new ExecutionPlanProviderRegistry(
                List.of(provider(RunOrigin.WORKBENCH, mock(AgentExecutionPlan.class)))));
    }

    private ExecutionPlanProvider provider(
            final RunOrigin supportedOrigin, final AgentExecutionPlan plan) {
        return new ExecutionPlanProvider() {
            @Override
            public boolean supports(RunOrigin origin) {
                return supportedOrigin == origin;
            }

            @Override
            public AgentExecutionPlan prepare(ChatRun run) {
                return plan;
            }
        };
    }

    private ChatRun chatRun() {
        return ChatRun.submit(ChatRunId.of("chat-run"), "chat-session", 1L,
                "chat-key", false, NOW);
    }

    private ChatRun workbenchRun() {
        return ChatRun.submit(ChatRunId.of("workbench-run"), "workbench-session", 2L,
                "workbench-key", false, RunOrigin.WORKBENCH,
                ExecutionContextReference.of(
                        "workbench-1:stage-implementation", "workbench-run"), NOW);
    }
}
