package com.example.agentweb.app.subagent;

import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.subagent.SubAgentCapabilitySelection;
import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentHookDefinition;
import com.example.agentweb.domain.subagent.SubAgentInvocation;
import com.example.agentweb.domain.subagent.SubAgentInvocationRepository;
import com.example.agentweb.domain.subagent.SubAgentInvocationTarget;
import com.example.agentweb.domain.subagent.SubAgentRepository;
import com.example.agentweb.domain.subagent.SubAgentUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 子 agent 提交时授权、精确版本和批次冻结测试。
 *
 * @author zhourui
 * @since 2026-11-07
 */
@ExtendWith(MockitoExtension.class)
class SubAgentBatchSubmissionServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-07T00:00:00Z");
    private static final int CONTEXT_WINDOW = 128000;
    private static final int HOOK_TIMEOUT = 30;

    @Mock private SubAgentRepository definitionRepository;
    @Mock private SubAgentInvocationRepository invocationRepository;
    @Mock private SubAgentCapabilityPublisher capabilityPublisher;
    @Mock private SubAgentSnapshotCodec snapshotCodec;
    @Mock private CurrentUserProvider currentUserProvider;

    private SubAgentBatchSubmissionService service;

    @BeforeEach
    void setUp() {
        service = new SubAgentBatchSubmissionService(
                definitionRepository, invocationRepository, capabilityPublisher,
                snapshotCodec, currentUserProvider, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void createsOneInvocationForEverySelectedTargetInSubmissionOrder() {
        SubAgentDefinition first = availableDefinition("agent-a", "reviewer", "user-1");
        SubAgentDefinition second = availableDefinition("agent-b", "tester", "user-1");
        when(definitionRepository.findById("agent-a")).thenReturn(Optional.of(first));
        when(definitionRepository.findById("agent-b")).thenReturn(Optional.of(second));
        when(currentUserProvider.currentUserId()).thenReturn("user-1");
        when(snapshotCodec.writeSnapshot(anyString(), anyInt(), anyString(),
                anyString(), any())).thenReturn("{}");

        boolean created = service.submitChat(
                "run-1",
                List.of(new SubAgentInvocationTarget("agent-a", 1),
                        new SubAgentInvocationTarget("agent-b", 1)),
                null, null, null, Set.of(), false);

        assertEquals(true, created);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SubAgentInvocation>> invocations =
                ArgumentCaptor.forClass(List.class);
        verify(invocationRepository).createBatch(
                anyString(), anyString(), anyString(), invocations.capture());
        assertEquals(List.of("agent-a", "agent-b"), invocations.getValue().stream()
                .map(SubAgentInvocation::getAgentId).toList());
        assertEquals(List.of(0, 1), invocations.getValue().stream()
                .map(SubAgentInvocation::getOrdinal).toList());
    }

    @Test
    void rejectsUnauthorizedAgentBeforeCreatingBatch() {
        SubAgentDefinition definition = availableDefinition(
                "agent-1", "reviewer", "another-user");
        definition.replaceGrants(definition.getVersion(), Set.of("another-user"),
                NOW.plusSeconds(4));
        when(definitionRepository.findById("agent-1")).thenReturn(Optional.of(definition));
        when(currentUserProvider.currentUserId()).thenReturn("user-1");

        assertThrows(SubAgentUnavailableException.class, () -> service.submitChat(
                "run-1", List.of(new SubAgentInvocationTarget("agent-1", 1)),
                null, null, null, Set.of(), false));

        verify(invocationRepository, never()).createBatch(
                anyString(), anyString(), anyString(), anyList());
    }

    @Test
    void rejectsDuplicateAgentTargets() {
        when(currentUserProvider.currentUserId()).thenReturn("user-1");
        assertThrows(IllegalArgumentException.class, () -> service.submitChat(
                "run-1",
                List.of(new SubAgentInvocationTarget("agent-1", 1),
                        new SubAgentInvocationTarget("agent-1", 2)),
                null, null, null, Set.of(), false));
    }

    private SubAgentDefinition availableDefinition(String id, String mention,
                                                    String userId) {
        SubAgentDefinition definition = SubAgentDefinition.create(
                id, config(mention, NOW.toString()), NOW);
        definition.publish(definition.getVersion(), config(mention, NOW.toString()),
                "admin-1", NOW.plusSeconds(1));
        definition.replaceGrants(definition.getVersion(), Set.of(userId),
                NOW.plusSeconds(2));
        return definition;
    }

    private SubAgentDraftConfig config(String mention, String prompt) {
        return SubAgentDraftConfig.builder()
                .mentionName(mention)
                .displayName(mention)
                .description("description")
                .endpoint("https://gateway.example/v1")
                .credentialReference("sub-agent-secret:TEST")
                .model("gpt-5")
                .reasoningEffort("high")
                .contextWindowTokens(CONTEXT_WINDOW)
                .skills(List.of(new SubAgentCapabilitySelection("review", "1.0.0", true)))
                .mcpServers(List.of(new SubAgentCapabilitySelection("repo", "1.0.0", true)))
                .hooks(List.of(new SubAgentHookDefinition(
                        "guard", "PreToolUse", "Bash", HOOK_TIMEOUT, "exit 0")))
                .globalPrompt(prompt)
                .build();
    }
}
