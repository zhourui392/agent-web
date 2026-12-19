package com.example.agentweb.domain.chat;

import com.example.agentweb.domain.shared.AgentType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link ChatSession} 的普通 Chat 与 Workbench Stage 会话不变量测试。
 *
 * @author alex
 * @since 2026-08-01
 */
class ChatSessionKindTest {

    private static final Instant CREATED_AT =
            Instant.parse("2026-08-01T10:00:00Z");
    private static final String STAGE_CONTEXT =
            "workbench-1:stage-implementation";

    @Test
    void sessionKindsShouldContainOnlyChatAndWorkbenchStage() {
        assertArrayEquals(
                new SessionKind[]{
                        SessionKind.CHAT, SessionKind.WORKBENCH_STAGE},
                SessionKind.values());
    }

    @Test
    void ordinaryConstructorShouldCreateChatSessionWithoutContext() {
        ChatSession chat = new ChatSession(
                "chat-1", AgentType.ANTIGRAVITY, "/workspace", CREATED_AT,
                new ArrayList<ChatMessage>());

        assertEquals(SessionKind.CHAT, chat.getSessionKind());
        assertNull(chat.getContextId());
        assertNull(chat.getRetiredAt());
    }

    @Test
    void restoredFactsShouldKeepKindAndContextConsistent() {
        assertThrows(IllegalArgumentException.class, () -> new ChatSession(
                "chat-1", AgentType.ANTIGRAVITY, "/workspace", CREATED_AT,
                new ArrayList<ChatMessage>(), SessionKind.CHAT,
                "forbidden-context", null));
        assertThrows(IllegalArgumentException.class, () -> new ChatSession(
                "stage-1", AgentType.ANTIGRAVITY, "/workspace", CREATED_AT,
                new ArrayList<ChatMessage>(), SessionKind.WORKBENCH_STAGE,
                " ", null));
    }

    @Test
    void ordinaryChatGuardShouldHideActiveAndRetiredWorkbenchStages() {
        ChatSession chat = new ChatSession(
                "chat-1", AgentType.ANTIGRAVITY, "/workspace", CREATED_AT,
                new ArrayList<ChatMessage>());
        ChatSession activeStage = stageSession();
        ChatSession retiredStage = new ChatSession(
                "stage-session-retired", AgentType.CODEX, "/workspace/product", CREATED_AT,
                null, SessionKind.WORKBENCH_STAGE, "workbench-1:stage-analysis", CREATED_AT.plusSeconds(1));
        retiredStage.setUserId("owner-1");
        retiredStage.setUserName("Alex");

        assertDoesNotThrow(chat::requireOrdinaryChat);
        ChatSessionNotFoundException activeError = assertThrows(
                ChatSessionNotFoundException.class,
                activeStage::requireOrdinaryChat);
        ChatSessionNotFoundException retiredError = assertThrows(
                ChatSessionNotFoundException.class,
                retiredStage::requireOrdinaryChat);
        assertFalse(activeError.getMessage().contains("WORKBENCH_STAGE"));
        assertFalse(retiredError.getMessage().contains("WORKBENCH_STAGE"));
    }

    private ChatSession stageSession() {
        ChatSession session = new ChatSession(
                "stage-session-1", AgentType.CODEX, "/workspace/product", CREATED_AT,
                null, SessionKind.WORKBENCH_STAGE, STAGE_CONTEXT, null);
        session.setUserId("owner-1");
        session.setUserName("Alex");
        return session;
    }

}
