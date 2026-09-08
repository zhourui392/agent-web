package com.example.agentweb.app.chatrun;

import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.RunOrigin;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ChatRun 启动参与者注册表构造期合同。
 *
 * @author alex
 * @since 2026-09-08
 */
class ChatRunStartParticipantRegistryTest {

    @Test
    void should_DispatchByOrigin_When_Complete() {
        ChatRunStartParticipant chat = participant(RunOrigin.CHAT);
        ChatRunStartParticipant workbench = participant(RunOrigin.WORKBENCH);
        ChatRunStartParticipantRegistry registry = assertDoesNotThrow(
                () -> new ChatRunStartParticipantRegistry(
                        Arrays.asList(chat, workbench)));

        registry.onStarted(ChatRunId.of("run-1"), RunOrigin.WORKBENCH);

        verify(workbench).onStarted(ChatRunId.of("run-1"));
    }

    @Test
    void should_Reject_When_OriginMissing() {
        ChatRunStartParticipant chat = participant(RunOrigin.CHAT);
        assertThrows(IllegalStateException.class,
                () -> new ChatRunStartParticipantRegistry(
                        Collections.singletonList(chat)));
    }

    private static ChatRunStartParticipant participant(RunOrigin origin) {
        ChatRunStartParticipant participant = mock(ChatRunStartParticipant.class);
        when(participant.origin()).thenReturn(origin);
        return participant;
    }
}
