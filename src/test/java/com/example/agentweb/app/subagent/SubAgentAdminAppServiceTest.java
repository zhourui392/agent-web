package com.example.agentweb.app.subagent;

import com.example.agentweb.domain.subagent.SubAgentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 子 agent 管理写入顺序与秘密副作用测试。
 *
 * @author alex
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
        SubAgentDraftInput invalid = new SubAgentDraftInput(
                "reviewer", "Reviewer", "", "https://gateway.example/v1",
                "secret-value", "", "high", null,
                List.of(), List.of(), List.of(), "");

        assertThrows(IllegalArgumentException.class,
                () -> service.create(invalid, "admin-1"));

        verifyNoInteractions(secretWriter);
    }
}
