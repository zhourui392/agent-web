package com.example.agentweb.app.chat;

import com.example.agentweb.app.agentrun.AgentCatalogService;
import com.example.agentweb.app.files.UploadFileStorage;
import com.example.agentweb.app.files.UploadPicStorage;
import com.example.agentweb.app.refinery.RecallObservationRecorder;
import com.example.agentweb.domain.agentrun.AgentRuntimeAvailability;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.chat.ChatSession;
import com.example.agentweb.domain.chat.SessionCache;
import com.example.agentweb.domain.chat.SessionRepository;
import com.example.agentweb.domain.mode.ChatMode;
import com.example.agentweb.domain.mode.ChatModeRepository;
import com.example.agentweb.domain.mode.ModeCapabilities;
import com.example.agentweb.domain.mode.ModeNotFoundException;
import com.example.agentweb.domain.mode.OrchestrationPolicy;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.slashcommand.SlashCommandExpander;
import com.example.agentweb.domain.worktree.WorkspacePathPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies direct mode binding and runtime checks on {@link ChatAppServiceImpl#startSession}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class ChatAppServiceImplModeBindingTest {

    @TempDir
    Path tempDir;

    private ChatModeRepository modeRepository;
    private ChatAppServiceImpl service;

    @BeforeEach
    void setUp() {
        SessionCache sessionCache = mock(SessionCache.class);
        SessionRepository sessionRepository = mock(SessionRepository.class);
        SlashCommandExpander expander = mock(SlashCommandExpander.class);
        UploadPicStorage picStorage = mock(UploadPicStorage.class);
        UploadFileStorage fileStorage = mock(UploadFileStorage.class);
        CurrentUserProvider currentUserProvider = mock(CurrentUserProvider.class);
        ChatAgentDefaults defaults = mock(ChatAgentDefaults.class);
        WorkspacePathPolicy pathPolicy = mock(WorkspacePathPolicy.class);
        modeRepository = mock(ChatModeRepository.class);

        when(currentUserProvider.currentUserId()).thenReturn("u1");
        when(currentUserProvider.currentUserName()).thenReturn("Alice");
        when(defaults.getChatDefaultAgent()).thenReturn(AgentType.CODEX);
        when(pathPolicy.requireExistingDirectory(anyString())).thenAnswer(inv -> inv.getArgument(0));

        AgentCatalogService catalog = new AgentCatalogService(() -> List.of(
                AgentRuntimeAvailability.availableEverywhere(AgentType.CODEX),
                AgentRuntimeAvailability.availableEverywhere(AgentType.ANTIGRAVITY),
                AgentRuntimeAvailability.availableEverywhere(AgentType.NATIVE)));

        service = new ChatAppServiceImpl(
                sessionCache, sessionRepository, expander, defaults, picStorage, fileStorage,
                Optional.<RecallObservationRecorder>empty(), currentUserProvider, catalog);
        service.configureWorkspacePathPolicy(pathPolicy);
        service.configureChatModeRepository(modeRepository);
    }

    @Test
    void startSessionWithoutModeIdLeavesSnapshotNull() {
        ChatSession session = service.startSession(
                new StartSessionCommand("CODEX", tempDir.toString(), null, null), "127.0.0.1");
        assertNull(session.getModeId());
        assertNull(session.getModeSnapshot());
    }

    @Test
    void startSessionBindsPlainModeForCodexAndAntigravity() {
        ChatMode plain = buildMode("m-plain", "u1", false);
        when(modeRepository.find("m-plain")).thenReturn(Optional.of(plain));

        ChatSession codex = service.startSession(
                new StartSessionCommand("CODEX", tempDir.toString(), null, "m-plain"), null);
        ChatSession agy = service.startSession(
                new StartSessionCommand("ANTIGRAVITY", tempDir.toString(), null, "m-plain"), null);

        assertEquals("m-plain", codex.getModeId());
        assertNotNull(codex.getModeSnapshot());
        assertEquals("m-plain", agy.getModeId());
    }

    @Test
    void startSessionBindsOrchestrationModeForCodexAndRejectsAntigravityAndNative() {
        ChatMode orch = buildMode("m-orch", "u1", true);
        when(modeRepository.find("m-orch")).thenReturn(Optional.of(orch));

        ChatSession codex = service.startSession(
                new StartSessionCommand("CODEX", tempDir.toString(), null, "m-orch"), null);
        assertEquals("m-orch", codex.getModeId());
        assertNotNull(codex.getModeSnapshot().getOrchestrationPolicy());

        assertThrows(IllegalArgumentException.class, () -> service.startSession(
                new StartSessionCommand("ANTIGRAVITY", tempDir.toString(), null, "m-orch"), null));
        assertThrows(IllegalArgumentException.class, () -> service.startSession(
                new StartSessionCommand("NATIVE", tempDir.toString(), null, "m-orch"), null));
    }

    @Test
    void startSessionRejectsForeignOrMissingMode() {
        ChatMode other = buildMode("m-other", "u2", false);
        when(modeRepository.find("m-other")).thenReturn(Optional.of(other));
        when(modeRepository.find("m-missing")).thenReturn(Optional.empty());

        assertThrows(ModeNotFoundException.class, () -> service.startSession(
                new StartSessionCommand("CODEX", tempDir.toString(), null, "m-other"), null));
        assertThrows(ModeNotFoundException.class, () -> service.startSession(
                new StartSessionCommand("CODEX", tempDir.toString(), null, "m-missing"), null));
    }

    private ChatMode buildMode(String id, String ownerId, boolean orchestrationEnabled) {
        ChatMode mode = ChatMode.create(
                id, ownerId, "mode-" + id, "Mode " + id, "desc", "prompt",
                null, null, null, ModeCapabilities.empty(), Instant.now());
        if (orchestrationEnabled) {
            mode.applyOrchestrationPolicy(OrchestrationPolicy.builder().enabled(true).build());
        }
        return mode;
    }
}
