package com.example.agentweb.app.subagent;

import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentRepository;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 子 agent 管理写入与配置清理测试。
 *
 * @author zhourui
 * @since 2026-11-07
 */
@ExtendWith(MockitoExtension.class)
class SubAgentAdminAppServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-07T00:00:00Z");

    @Mock private SubAgentRepository repository;
    @Mock private SubAgentCapabilityPublisher capabilityPublisher;

    private SubAgentAdminAppService service;

    @BeforeEach
    void setUp() {
        service = new SubAgentAdminAppService(
                repository, capabilityPublisher,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void rejectsInvalidReasoningEffortBeforeSaving() {
        when(repository.findByMentionName("reviewer"))
                .thenReturn(Optional.empty());
        SubAgentDraftInput invalid = SubAgentDraftInput.builder()
                .mentionName("reviewer")
                .displayName("Reviewer")
                .reasoningEffort("123 invalid!")
                .build();

        assertThrows(IllegalArgumentException.class,
                () -> service.create(invalid, "admin-1"));

        verify(repository, never()).save(any());
    }

    @Test
    void preservesWorkspaceAccessWhenCreatingSubAgent() {
        when(repository.findByMentionName("coder"))
                .thenReturn(Optional.empty());
        SubAgentDraftInput input = SubAgentDraftInput.builder()
                .mentionName("coder")
                .displayName("Coder")
                .workspaceAccess(SubAgentWorkspaceAccess.ISOLATED_WRITE)
                .build();

        SubAgentDefinition created = service.create(input, "admin-1");

        assertEquals(SubAgentWorkspaceAccess.ISOLATED_WRITE,
                created.getDraft().getWorkspaceAccess());
        assertEquals("", created.getDraft().getEndpoint());
        assertEquals("", created.getDraft().getModel());
        assertEquals("", created.getDraft().getReasoningEffort());
        assertFalse(created.getDraft().hasCredentialReference());
        assertNull(created.getDraft().getContextWindowTokens());
    }

    @Test
    void saveDraftClearsLegacyEndpointAndCredentialReference() {
        SubAgentDraftConfig legacy = SubAgentDraftConfig.builder()
                .mentionName("reviewer")
                .displayName("Reviewer")
                .endpoint("https://gateway.example/v1")
                .credentialReference("sub-agent-secret:OLD")
                .model("gpt-5")
                .reasoningEffort("high")
                .build();
        SubAgentDefinition definition = SubAgentDefinition.create("agent-legacy", legacy, NOW);
        definition.publish(definition.getVersion(), legacy, "admin-1", NOW.plusSeconds(1));
        long expectedVersion = definition.getVersion();
        when(repository.findById("agent-legacy")).thenReturn(Optional.of(definition));
        when(repository.findByMentionName("reviewer")).thenReturn(Optional.of(definition));

        SubAgentDraftInput input = SubAgentDraftInput.builder()
                .mentionName("reviewer")
                .displayName("Reviewer")
                .build();
        SubAgentDefinition updated = service.saveDraft("agent-legacy", expectedVersion, input, "admin-1");

        assertEquals("", updated.getDraft().getEndpoint());
        assertFalse(updated.getDraft().hasCredentialReference());
        assertEquals("https://gateway.example/v1",
                updated.requireRevision(1).getConfiguration().getEndpoint());
        assertEquals("sub-agent-secret:OLD",
                updated.requireRevision(1).getConfiguration().getCredentialReference());
    }

    @Test
    void preservesAntigravityAgentTypeWhenCreatingSubAgent() {
        when(repository.findByMentionName("agy-reviewer")).thenReturn(Optional.empty());
        SubAgentDraftInput input = SubAgentDraftInput.builder()
                .agentType(AgentType.ANTIGRAVITY)
                .mentionName("agy-reviewer")
                .displayName("AGY Reviewer")
                .build();

        SubAgentDefinition created = service.create(input, "admin-1");

        assertEquals(AgentType.ANTIGRAVITY, created.getDraft().getAgentType());
    }
}
