package com.example.agentweb.app.chatrun;

import com.example.agentweb.app.agentrun.port.AgentGateway;
import com.example.agentweb.app.agentrun.AgentCatalogService;
import com.example.agentweb.app.common.AfterCommitExecutor;
import com.example.agentweb.app.runtime.port.AgentExecutionGateway;
import com.example.agentweb.app.runtime.port.ChatRunRuntimeHandleStore;
import com.example.agentweb.app.runtime.port.ChatRunRuntimeSelectionStore;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.domain.chat.ChatSession;
import com.example.agentweb.domain.chat.SessionKind;
import com.example.agentweb.domain.chat.ChatSessionNotFoundException;
import com.example.agentweb.domain.chat.SessionRepository;
import com.example.agentweb.domain.chatrun.ActiveChatRunExistsException;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunActivityGuard;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunNotFoundException;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.chatrun.ChatRunStatus;
import com.example.agentweb.domain.chatrun.ExecutionContextReference;
import com.example.agentweb.domain.chatrun.RunOrigin;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.agentrun.AgentRuntimeUnavailableException;
import com.example.agentweb.app.runtime.port.AgentRuntimeSurface;
import com.example.agentweb.infra.runtime.profile.AgentRuntimeProfile;
import com.example.agentweb.infra.runtime.profile.AgentRuntimeProfileCatalog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * @author zhourui(V33215020)
 * @since 2026-07-22
 */
class ChatRunAppServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-07-22T10:00:00Z");

    private SessionRepository sessionRepository;
    private ChatRunRepository runRepository;
    private ChatRunEventStore eventStore;
    private ChatRunEventHub eventHub;
    private ChatRunLauncher launcher;
    private ChatRunQueryService queryService;
    private ChatRunStreamSettings settings;
    private ChatRunActivityGuard activityGuard;
    private AgentGateway gateway;
    private AgentCatalogService agentCatalogService;
    private ChatRunTerminalFinalizer terminalFinalizer;
    private ChatRunAppServiceImpl service;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(SessionRepository.class);
        runRepository = mock(ChatRunRepository.class);
        eventStore = mock(ChatRunEventStore.class);
        eventHub = mock(ChatRunEventHub.class);
        launcher = mock(ChatRunLauncher.class);
        queryService = mock(ChatRunQueryService.class);
        settings = mock(ChatRunStreamSettings.class);
        when(settings.getMaxActiveRuns()).thenReturn(8);
        activityGuard = mock(ChatRunActivityGuard.class);
        gateway = mock(AgentGateway.class);
        agentCatalogService = mock(AgentCatalogService.class);
        terminalFinalizer = mock(ChatRunTerminalFinalizer.class);
        ChatRunEventAppender appender = new ChatRunEventAppender(
                runRepository, eventStore, eventHub, new AfterCommitExecutor());
        ChatRunIdGenerator idGenerator = mock(ChatRunIdGenerator.class);
        when(idGenerator.nextId()).thenReturn(ChatRunId.of("run-1"));
        service = new ChatRunAppServiceImpl(sessionRepository, runRepository, eventStore, appender,
                launcher, queryService, idGenerator,
                Clock.fixed(NOW, ZoneOffset.UTC), settings, activityGuard, action -> action.get(),
                agentCatalogService, terminalFinalizer);
    }

    @Test
    void submit_should_persist_user_run_and_first_event_before_launch() {
        ChatSession session = session("session-1");
        when(sessionRepository.findById("session-1")).thenReturn(session);
        when(runRepository.findBySessionAndIdempotencyKey("session-1", "key-1"))
                .thenReturn(Optional.<ChatRun>empty());
        when(sessionRepository.addMessageReturningId(eq("session-1"), any())).thenReturn(11L);
        when(eventStore.appendAssigned(eq(ChatRunId.of("run-1")), any(), anyList(), eq(NOW)))
                .thenAnswer(invocation -> Collections.singletonList(
                        new ChatRunEvent(ChatRunId.of("run-1"), 1L, "run_status",
                                "{\"status\":\"PENDING\"}", 20, NOW)));

        ChatRunSubmission result = service.submit(new SubmitChatRunCommand(
                "session-1", "question", null, true, "key-1"));

        assertEquals("run-1", result.getRunId());
        assertEquals(ChatRunStatus.PENDING, result.getStatus());
        assertEquals(1L, result.getLastEventSeq());
        assertFalse(result.isDuplicated());
        InOrder order = inOrder(sessionRepository, runRepository, eventStore, launcher);
        order.verify(sessionRepository).addMessageReturningId(eq("session-1"), any());
        order.verify(runRepository).add(any(ChatRun.class));
        order.verify(eventStore).appendAssigned(eq(ChatRunId.of("run-1")), any(), anyList(), eq(NOW));
        order.verify(launcher).launch(ChatRunId.of("run-1"));
    }

    @Test
    void submit_with_same_idempotency_key_should_return_existing_without_side_effects() {
        when(sessionRepository.findById("session-1")).thenReturn(session("session-1"));
        ChatRun existing = ChatRun.submit(ChatRunId.of("existing"), "session-1", 10L, "key-1", NOW);
        when(runRepository.findBySessionAndIdempotencyKey("session-1", "key-1"))
                .thenReturn(Optional.of(existing));

        ChatRunSubmission result = service.submit(new SubmitChatRunCommand(
                "session-1", "question", null, true, "key-1"));

        assertEquals("existing", result.getRunId());
        assertTrue(result.isDuplicated());
        verify(sessionRepository, never()).addMessageReturningId(any(), any());
        verify(runRepository, never()).add(any());
        verify(launcher, never()).launch(any());
    }

    @Test
    void submit_without_profiles_should_keep_cli_login_compatibility() {
        ChatRunRuntimeSelectionStore selectionStore = mock(ChatRunRuntimeSelectionStore.class);
        ChatRunIdGenerator idGenerator = mock(ChatRunIdGenerator.class);
        when(idGenerator.nextId()).thenReturn(ChatRunId.of("run-1"));
        ChatRunAppServiceImpl runtimeAwareService = new ChatRunAppServiceImpl(
                sessionRepository, runRepository, eventStore,
                new ChatRunEventAppender(runRepository, eventStore, eventHub,
                        new AfterCommitExecutor()),
                launcher, queryService, idGenerator,
                Clock.fixed(NOW, ZoneOffset.UTC), settings, activityGuard,
                action -> action.get(), agentCatalogService, terminalFinalizer,
                mock(AgentExecutionGateway.class), mock(ChatRunRuntimeHandleStore.class),
                new AgentRuntimeProfileCatalog(Collections.emptyList()), selectionStore);
        when(sessionRepository.findById("session-1")).thenReturn(session("session-1"));
        when(runRepository.findBySessionAndIdempotencyKey("session-1", "key-profileless"))
                .thenReturn(Optional.<ChatRun>empty());
        when(sessionRepository.addMessageReturningId(eq("session-1"), any())).thenReturn(11L);
        when(eventStore.appendAssigned(eq(ChatRunId.of("run-1")), any(), anyList(), eq(NOW)))
                .thenReturn(Collections.singletonList(new ChatRunEvent(
                        ChatRunId.of("run-1"), 1L, "run_status",
                        "{\"status\":\"PENDING\"}", 20, NOW)));
        ChatRunSubmission result = runtimeAwareService.submit(new SubmitChatRunCommand(
                "session-1", "question", null, true, "key-profileless"));

        assertEquals("run-1", result.getRunId());
        verifyNoInteractions(selectionStore);
    }

    @Test
    void submit_should_keep_cli_login_when_session_agent_has_no_profile() {
        ChatRunRuntimeSelectionStore selectionStore = mock(ChatRunRuntimeSelectionStore.class);
        ChatRunIdGenerator idGenerator = mock(ChatRunIdGenerator.class);
        when(idGenerator.nextId()).thenReturn(ChatRunId.of("run-1"));
        ChatRunAppServiceImpl runtimeAwareService = new ChatRunAppServiceImpl(
                sessionRepository, runRepository, eventStore,
                new ChatRunEventAppender(runRepository, eventStore, eventHub,
                        new AfterCommitExecutor()),
                launcher, queryService, idGenerator,
                Clock.fixed(NOW, ZoneOffset.UTC), settings, activityGuard,
                action -> action.get(), agentCatalogService, terminalFinalizer,
                mock(AgentExecutionGateway.class), mock(ChatRunRuntimeHandleStore.class),
                new AgentRuntimeProfileCatalog(List.of(codexProfile())), selectionStore);
        when(sessionRepository.findById("session-1"))
                .thenReturn(session("session-1", AgentType.CLAUDE, "local"));
        when(runRepository.findBySessionAndIdempotencyKey("session-1", "key-claude"))
                .thenReturn(Optional.<ChatRun>empty());
        when(sessionRepository.addMessageReturningId(eq("session-1"), any())).thenReturn(11L);
        when(eventStore.appendAssigned(eq(ChatRunId.of("run-1")), any(), anyList(), eq(NOW)))
                .thenReturn(Collections.singletonList(new ChatRunEvent(
                        ChatRunId.of("run-1"), 1L, "run_status",
                        "{\"status\":\"PENDING\"}", 20, NOW)));

        ChatRunSubmission result = runtimeAwareService.submit(new SubmitChatRunCommand(
                "session-1", "hi", null, false, "key-claude"));

        assertEquals("run-1", result.getRunId());
        verifyNoInteractions(selectionStore);
    }

    @Test
    void submitShouldHideWorkbenchRunReturnedByOrdinaryChatIdempotencyLookup() {
        when(sessionRepository.findById("session-1")).thenReturn(session("session-1"));
        ChatRun workbenchRun = ChatRun.submit(
                ChatRunId.of("workbench-run"), "session-1", 10L, "key-1", false,
                RunOrigin.WORKBENCH,
                ExecutionContextReference.of(
                        "workbench-1:stage-implementation",
                        "workbench-run"),
                NOW);
        when(runRepository.findBySessionAndIdempotencyKey("session-1", "key-1"))
                .thenReturn(Optional.of(workbenchRun));

        ChatRunNotFoundException error = assertThrows(
                ChatRunNotFoundException.class, () -> service.submit(
                        new SubmitChatRunCommand(
                                "session-1", "question", null, true, "key-1")));

        assertFalse(error.getMessage().contains("WORKBENCH"));
        verify(sessionRepository, never()).addMessageReturningId(any(), any());
        verify(runRepository, never()).add(any());
        verifyNoInteractions(agentCatalogService, queryService, activityGuard,
                eventStore, launcher, gateway);
    }

    @Test
    void submitShouldHideWorkbenchSessionBeforeIdempotencyLookupOrAnySideEffect() {
        when(sessionRepository.findById("stage-session-1"))
                .thenReturn(workbenchSession("stage-session-1"));

        assertThrows(ChatSessionNotFoundException.class, () -> service.submit(
                new SubmitChatRunCommand(
                        "stage-session-1", "question", null, true,
                        "same-key")));

        verify(runRepository, never()).findBySessionAndIdempotencyKey(any(), any());
        verify(runRepository, never()).add(any(ChatRun.class));
        verify(sessionRepository, never()).addMessageReturningId(any(), any());
        verifyNoInteractions(agentCatalogService, queryService, activityGuard,
                eventStore, launcher, gateway);
    }

    @Test
    void submit_with_active_run_should_reject_before_writing_message() {
        when(sessionRepository.findById("session-1")).thenReturn(session("session-1"));
        when(runRepository.findBySessionAndIdempotencyKey("session-1", "key-2"))
                .thenReturn(Optional.<ChatRun>empty());
        org.mockito.Mockito.doThrow(new ActiveChatRunExistsException("session-1"))
                .when(activityGuard).requireInactive("session-1");

        assertThrows(ActiveChatRunExistsException.class, () -> service.submit(
                new SubmitChatRunCommand("session-1", "question", null, true, "key-2")));

        verify(sessionRepository, never()).addMessageReturningId(any(), any());
        verify(runRepository, never()).findActiveBySessionId(any());
    }

    @Test
    void submit_when_bound_native_runtime_became_unavailable_should_reject_before_writing_message() {
        ChatSession session = session("session-1", AgentType.NATIVE, "test");
        when(sessionRepository.findById("session-1")).thenReturn(session);
        when(runRepository.findBySessionAndIdempotencyKey("session-1", "key-2"))
                .thenReturn(Optional.<ChatRun>empty());
        org.mockito.Mockito.doThrow(new AgentRuntimeUnavailableException(
                        "AGENT_RUNTIME_UNAVAILABLE", "native disabled"))
                .when(agentCatalogService).requireChatAvailable(AgentType.NATIVE, "test");

        assertThrows(AgentRuntimeUnavailableException.class, () -> service.submit(
                new SubmitChatRunCommand("session-1", "question", null, true, "key-2")));

        verify(sessionRepository, never()).addMessageReturningId(any(), any());
        verify(runRepository, never()).add(any());
    }

    @Test
    void submit_when_global_capacity_is_reached_should_reject_before_writing_message() {
        when(sessionRepository.findById("session-1")).thenReturn(session("session-1"));
        when(runRepository.findBySessionAndIdempotencyKey("session-1", "key-2"))
                .thenReturn(Optional.<ChatRun>empty());
        when(queryService.countActiveRuns()).thenReturn(8L);

        assertThrows(RunCapacityExceededException.class, () -> service.submit(
                new SubmitChatRunCommand("session-1", "question", null, true, "key-2")));

        verify(sessionRepository, never()).addMessageReturningId(any(), any());
        verify(runRepository, never()).add(any());
    }

    @Test
    void find_should_hide_run_when_owning_session_is_invisible() {
        ChatRun run = ChatRun.submit(ChatRunId.of("run-1"), "other-session", 10L, "key", NOW);
        when(runRepository.findById(ChatRunId.of("run-1"))).thenReturn(Optional.of(run));
        when(sessionRepository.findById("other-session")).thenReturn(null);

        assertThrows(ChatRunNotFoundException.class, () -> service.find("run-1"));
    }

    @Test
    void findShouldHideOwnerVisibleWorkbenchRunBeforeReadingEvents() {
        ChatRun run = workbenchRun(ChatRunId.of("workbench-run"));
        when(runRepository.findById(run.getId())).thenReturn(Optional.of(run));
        when(sessionRepository.findById("stage-session-1"))
                .thenReturn(workbenchSession("stage-session-1"));

        ChatRunNotFoundException error = assertThrows(
                ChatRunNotFoundException.class, () -> service.find("workbench-run"));

        assertFalse(error.getMessage().contains("WORKBENCH"));
        verifyNoInteractions(eventStore);
    }

    @Test
    void stop_running_run_should_persist_cancel_request_then_stop_process_after_commit() {
        ChatRun run = ChatRun.submit(ChatRunId.of("run-1"), "session-1", 10L, "key", NOW.minusSeconds(2));
        run.start(NOW.minusSeconds(1));
        when(runRepository.findById(ChatRunId.of("run-1"))).thenReturn(Optional.of(run));
        when(sessionRepository.findById("session-1")).thenReturn(session("session-1"));
        when(eventStore.appendAssigned(eq(ChatRunId.of("run-1")), any(), anyList(), eq(NOW)))
                .thenReturn(Collections.<ChatRunEvent>emptyList());

        ChatRunView result = service.stop("run-1");

        assertEquals(ChatRunStatus.CANCEL_REQUESTED, result.getStatus());
        ArgumentCaptor<ChatRun> saved = ArgumentCaptor.forClass(ChatRun.class);
        verify(runRepository).update(saved.capture());
        assertEquals(ChatRunStatus.CANCEL_REQUESTED, saved.getValue().getStatus());
        ArgumentCaptor<List<ChatRunEventDraft>> drafts = listCaptor();
        verify(eventStore).appendAssigned(
                eq(ChatRunId.of("run-1")), any(), drafts.capture(), eq(NOW));
        assertEquals(1, drafts.getValue().size());
        assertEquals("run_status", drafts.getValue().get(0).getEventType());
        verifyNoInteractions(gateway);
        verify(terminalFinalizer, never()).finalizeFirstTerminal(any(), any());
    }

    @Test
    void runtimeAwareStopWithoutHandleShouldPersistCancellationWithoutLegacyStop() {
        AgentExecutionGateway executionGateway = mock(AgentExecutionGateway.class);
        ChatRunRuntimeHandleStore handleStore = mock(ChatRunRuntimeHandleStore.class);
        ChatRunAppServiceImpl runtimeAwareService = runtimeAwareService(
                executionGateway, handleStore);
        ChatRun run = ChatRun.submit(
                ChatRunId.of("run-legacy"), "session-1", 10L,
                "key-legacy", NOW.minusSeconds(2));
        run.start(NOW.minusSeconds(1));
        when(runRepository.findById(run.getId())).thenReturn(Optional.of(run));
        when(sessionRepository.findById("session-1")).thenReturn(session("session-1"));
        when(handleStore.find(run.getId())).thenReturn(Optional.empty());
        when(eventStore.appendAssigned(eq(run.getId()), any(), anyList(), eq(NOW)))
                .thenReturn(Collections.emptyList());

        runtimeAwareService.stop(run.getId().getValue());

        verifyNoInteractions(gateway);
        verifyNoInteractions(executionGateway);
    }

    @Test
    void runtimeAwareStopWithHandleShouldUseCommonExecutionGatewayOnly() {
        AgentExecutionGateway executionGateway = mock(AgentExecutionGateway.class);
        ChatRunRuntimeHandleStore handleStore = mock(ChatRunRuntimeHandleStore.class);
        ChatRunAppServiceImpl runtimeAwareService = runtimeAwareService(
                executionGateway, handleStore);
        ChatRun run = ChatRun.submit(
                ChatRunId.of("run-common"), "session-1", 10L,
                "key-common", NOW.minusSeconds(2));
        run.start(NOW.minusSeconds(1));
        RuntimeHandle handle = new RuntimeHandle("run-common", "handle-common");
        when(runRepository.findById(run.getId())).thenReturn(Optional.of(run));
        when(sessionRepository.findById("session-1")).thenReturn(session("session-1"));
        when(handleStore.find(run.getId())).thenReturn(Optional.of(handle));
        when(eventStore.appendAssigned(eq(run.getId()), any(), anyList(), eq(NOW)))
                .thenReturn(Collections.emptyList());

        runtimeAwareService.stop(run.getId().getValue());

        verify(executionGateway).requestStop(handle);
        verify(gateway, never()).stopStream(any());
    }

    @Test
    void stopPendingRunShouldCancelAndUseTerminalFinalizerWithoutLegacyGateway() {
        ChatRun run = ChatRun.submit(
                ChatRunId.of("run-pending"), "session-1", 10L,
                "key-pending", NOW.minusSeconds(1));
        when(runRepository.findById(ChatRunId.of("run-pending")))
                .thenReturn(Optional.of(run));
        when(sessionRepository.findById("session-1"))
                .thenReturn(session("session-1"));

        ChatRunView result = service.stop("run-pending");

        assertEquals(ChatRunStatus.CANCELLED, result.getStatus());
        verify(terminalFinalizer).finalizeFirstTerminal(run, NOW);
        verify(runRepository, never()).update(any(ChatRun.class));
        verify(eventStore, never()).appendAssigned(any(), any(), anyList(), any());
        verifyNoInteractions(gateway);
    }

    @Test
    void stopTerminalRunShouldBeNoOpWithoutFinalizerEventOrGateway() {
        ChatRun run = ChatRun.submit(
                ChatRunId.of("run-terminal"), "session-1", 10L,
                "key-terminal", NOW.minusSeconds(2));
        run.fail("EXECUTION_FAILED", "already failed", 17, NOW.minusSeconds(1));
        when(runRepository.findById(ChatRunId.of("run-terminal")))
                .thenReturn(Optional.of(run));
        when(sessionRepository.findById("session-1"))
                .thenReturn(session("session-1"));

        ChatRunView result = service.stop("run-terminal");

        assertEquals(ChatRunStatus.FAILED, result.getStatus());
        verify(terminalFinalizer, never()).finalizeFirstTerminal(any(), any());
        verify(runRepository, never()).update(any(ChatRun.class));
        verify(eventStore, never()).appendAssigned(any(), any(), anyList(), any());
        verifyNoInteractions(gateway);
    }

    @Test
    void stopShouldHideWorkbenchRunBeforeMutationEventOrProcessStop() {
        ChatRun run = workbenchRun(ChatRunId.of("workbench-run"));
        run.start(NOW.minusSeconds(1));
        when(runRepository.findById(run.getId())).thenReturn(Optional.of(run));
        when(sessionRepository.findById("stage-session-1"))
                .thenReturn(workbenchSession("stage-session-1"));

        assertThrows(ChatRunNotFoundException.class,
                () -> service.stop("workbench-run"));

        assertEquals(ChatRunStatus.RUNNING, run.getStatus());
        verify(runRepository, never()).update(any(ChatRun.class));
        verifyNoInteractions(eventStore, gateway);
    }

    private AgentRuntimeProfile codexProfile() {
        return new AgentRuntimeProfile("codex-local", AgentType.CODEX, null, null,
                "gpt-5.6-sol", Set.of("gpt-5.6-sol"), "high", Set.of("high"),
                null, Set.of(AgentRuntimeSurface.CHAT),
                Set.of(com.example.agentweb.domain.runtime.RunMode.DISCUSS_READ_ONLY,
                        com.example.agentweb.domain.runtime.RunMode.MODIFY_WORKSPACE),
                true);
    }

    private ChatSession session(String id) {
        return session(id, AgentType.CODEX, null);
    }

    private ChatRunAppServiceImpl runtimeAwareService(
            AgentExecutionGateway executionGateway,
            ChatRunRuntimeHandleStore handleStore) {
        ChatRunIdGenerator idGenerator = mock(ChatRunIdGenerator.class);
        return new ChatRunAppServiceImpl(
                sessionRepository, runRepository, eventStore,
                new ChatRunEventAppender(runRepository, eventStore, eventHub,
                        new AfterCommitExecutor()),
                launcher, queryService, idGenerator,
                Clock.fixed(NOW, ZoneOffset.UTC), settings, activityGuard,
                action -> action.get(), agentCatalogService, terminalFinalizer,
                executionGateway, handleStore,
                new AgentRuntimeProfileCatalog(Collections.emptyList()),
                mock(ChatRunRuntimeSelectionStore.class));
    }

    private ChatSession session(String id, AgentType type, String env) {
        ChatSession session = new ChatSession(id, type, "/workspace", NOW,
                Collections.emptyList());
        session.setEnv(env);
        return session;
    }

    private ChatSession workbenchSession(String id) {
        ChatSession session = new ChatSession(
                id, AgentType.CODEX, "/workspace", NOW,
                null, SessionKind.WORKBENCH_STAGE, "workbench-1:stage-implementation", null);
        session.setUserId("owner-1");
        session.setUserName("Alex");
        session.setEnv("local");
        return session;
    }

    private ChatRun workbenchRun(ChatRunId id) {
        return ChatRun.submit(
                id, "stage-session-1", 10L, "workbench-key", false,
                RunOrigin.WORKBENCH,
                ExecutionContextReference.of(
                        "workbench-1:stage-implementation", id.getValue()),
                NOW.minusSeconds(2));
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<ChatRunEventDraft>> listCaptor() {
        return ArgumentCaptor.forClass((Class) List.class);
    }
}
