package com.example.agentweb.app.subagent;

import com.example.agentweb.domain.subagent.SubAgentDefinition;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 子 agent 管理写入顺序与秘密副作用测试。
 *
 * @author zhourui
 * @since 2026-11-07
 */
@ExtendWith(MockitoExtension.class)
class SubAgentAdminAppServiceTest {

    @Mock private SubAgentRepository repository;
    @Mock private SubAgentSecretWriter secretWriter;
    @Mock private SubAgentCapabilityPublisher capabilityPublisher;

    private SubAgentAdminAppService service;

    @BeforeEach
    void setUp() {
        service = new SubAgentAdminAppService(
                repository, secretWriter, capabilityPublisher,
                Clock.fixed(Instant.parse("2026-11-07T00:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void rejectsInvalidConfigBeforeWritingTheApiKey() {
        when(repository.findByMentionName("reviewer"))
                .thenReturn(Optional.empty());
        SubAgentDraftInput invalid = SubAgentDraftInput.builder()
                .mentionName("reviewer")
                .displayName("Reviewer")
                .endpoint("https://gateway.example/v1")
                .apiKey("secret-value")
                .model("")
                .reasoningEffort("high")
                .build();

        assertThrows(IllegalArgumentException.class,
                () -> service.create(invalid, "admin-1"));

        verifyNoInteractions(secretWriter);
    }

    @Test
    void preservesWorkspaceAccessWhenCreatingSubAgent() {
        when(repository.findByMentionName("coder"))
                .thenReturn(Optional.empty());
        when(secretWriter.write("secret-value")).thenReturn("sub-agent-secret:k1");
        SubAgentDraftInput input = SubAgentDraftInput.builder()
                .mentionName("coder")
                .displayName("Coder")
                .endpoint("https://gateway.example/v1")
                .apiKey("secret-value")
                .model("gpt-5")
                .reasoningEffort("high")
                .workspaceAccess(SubAgentWorkspaceAccess.ISOLATED_WRITE)
                .build();

        SubAgentDefinition created = service.create(input, "admin-1");

        assertEquals(SubAgentWorkspaceAccess.ISOLATED_WRITE,
                created.getDraft().getWorkspaceAccess());
    }
}
