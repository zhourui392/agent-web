package com.example.agentweb.app.subagent;

import com.example.agentweb.app.runtime.port.AgentExecutionGateway;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.chat.ChatSession;
import com.example.agentweb.domain.chat.SessionRepository;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.subagent.SubAgentInvocationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 子调用读取入口的运行归属与 Workbench 路径绑定测试。
 *
 * @author alex
 * @since 2026-11-07
 */
class SubAgentInvocationAppServiceTest {

    private ChatRunRepository runRepository;
    private SessionRepository sessionRepository;
    private CurrentUserProvider currentUserProvider;
    private SubAgentInvocationAppService service;

    @BeforeEach
    void setUp() {
        runRepository = mock(ChatRunRepository.class);
        sessionRepository = mock(SessionRepository.class);
        currentUserProvider = mock(CurrentUserProvider.class);
        service = new SubAgentInvocationAppService(
                mock(SubAgentInvocationRepository.class), runRepository,
                sessionRepository, currentUserProvider,
                mock(SubAgentBatchRunCoordinator.class),
                mock(AgentExecutionGateway.class),
                mock(SubAgentSnapshotCodec.class));
    }

    @Test
    void rejectsAWorkbenchRunOnTheOrdinaryChatEndpoint() {
        ChatRun run = ownedRun();
        org.mockito.Mockito.doThrow(new IllegalArgumentException("ordinary chat required"))
                .when(run).requireOrdinaryChat();

        assertThrows(IllegalArgumentException.class,
                () -> service.list("run-1"));
    }

    private ChatRun ownedRun() {
        ChatRun run = mock(ChatRun.class);
        ChatSession session = mock(ChatSession.class);
        when(run.getSessionId()).thenReturn("session-1");
        when(runRepository.findById(ChatRunId.of("run-1")))
                .thenReturn(Optional.of(run));
        when(sessionRepository.findById("session-1")).thenReturn(session);
        when(session.getUserId()).thenReturn("user-1");
        when(currentUserProvider.currentUserId()).thenReturn("user-1");
        return run;
    }
}
