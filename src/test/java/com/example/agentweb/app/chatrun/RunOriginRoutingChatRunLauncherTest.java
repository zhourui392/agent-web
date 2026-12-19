package com.example.agentweb.app.chatrun;

import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunNotFoundException;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.chatrun.ExecutionContextReference;
import com.example.agentweb.domain.chatrun.RunOrigin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * ChatRun 来源到唯一 launcher 的路由测试。
 *
 * @author alex
 * @since 2026-08-01
 */
class RunOriginRoutingChatRunLauncherTest {

    private static final Instant NOW =
            Instant.parse("2026-08-01T00:00:00Z");

    private ChatRunRepository runRepository;
    private ChatRunLauncher legacyLauncher;

    @BeforeEach
    void setUp() {
        runRepository = mock(ChatRunRepository.class);
        legacyLauncher = mock(ChatRunLauncher.class);
    }

    @Test
    void ordinaryChatIncludingRecallShouldStayOnLegacyRoute() {
        ChatRun run = ChatRun.submit(
                ChatRunId.of("chat-recall"), "session-1", 1L,
                "chat-key", true, NOW);
        when(runRepository.findById(run.getId()))
                .thenReturn(Optional.of(run));
        RunOriginRoutingChatRunLauncher router = new RunOriginRoutingChatRunLauncher(
                runRepository, legacyLauncher);

        router.launch(run.getId());

        verify(legacyLauncher).launch(run.getId());
    }

    @Test
    void historicalRunCannotReachTheChatLauncher() {
        ChatRun run = workbenchRun();
        when(runRepository.findById(run.getId())).thenReturn(Optional.of(run));
        RunOriginRoutingChatRunLauncher router = new RunOriginRoutingChatRunLauncher(
                runRepository, legacyLauncher);

        assertThrows(ChatRunNotFoundException.class, () -> router.launch(run.getId()));

        verifyNoInteractions(legacyLauncher);
    }

    private ChatRun workbenchRun() {
        return ChatRun.submit(
                ChatRunId.of("workbench-run"), "session-1", 1L,
                "workbench-key", false, RunOrigin.WORKBENCH,
                ExecutionContextReference.of(
                        "workbench-1:stage-implementation", "workbench-run"), NOW);
    }
}
