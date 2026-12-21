package com.example.agentweb.domain.mode;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ModeSnapshot JSON 冻结与 chat_session 切换语义回归。
 *
 * @author alex
 * @since 2026-08-20
 */
class ModeSnapshotTest {

    @Test
    void snapshotSurvivesJacksonRoundTrip() throws Exception {
        ModeSnapshot snapshot = new ModeSnapshot("m1", "code-review", "评审", "描述",
                "提示词", "gpt-5.4", "high",
                List.of(new ModeCapabilities.CommandRef("cmd", "1",
                        ChatModeTest.hashOf("cmd"), 0)),
                List.of(),
                List.of(new ModeCapabilities.McpServerRef("mcp", "2",
                        ChatModeTest.hashOf("mcp"), "READ", "STDIO", 1)));
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(snapshot);
        ModeSnapshot restored = mapper.readValue(json, ModeSnapshot.class);
        assertEquals(snapshot.snapshotHash(), restored.snapshotHash());
        assertEquals(1, restored.getMcpServers().size());
        assertEquals("READ", restored.getMcpServers().get(0).getMaximumAccess());
        assertNull(restored.getOrchestrationPolicy());
    }

    @Test
    void legacyJsonWithPermissionModeAndWithoutOrchestrationPolicyKeepsOriginalHashAndFrozenCopyDoesNotDrift() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ModeSnapshot baseline = new ModeSnapshot("m1", "code-review", "评审", "描述",
                "提示词", "gpt-5.4", "high",
                List.of(), List.of(), List.of());
        String legacyJson = "{\"sourceModeId\":\"m1\",\"identifier\":\"code-review\","
                + "\"displayName\":\"评审\",\"description\":\"描述\",\"defaultPrompt\":\"提示词\","
                + "\"permissionMode\":\"plan\",\"model\":\"gpt-5.4\",\"effort\":\"high\","
                + "\"commands\":[],\"skills\":[],\"mcpServers\":[]}";
        ModeSnapshot restoredLegacy = mapper.readValue(legacyJson, ModeSnapshot.class);
        assertNull(restoredLegacy.getOrchestrationPolicy());
        assertEquals(baseline.snapshotHash(), restoredLegacy.snapshotHash());

        OrchestrationPolicy policy = OrchestrationPolicy.builder()
                .enabled(true)
                .roleScopeMode(OrchestrationPolicy.RoleScopeMode.ALLOW_LIST)
                .allowedAgentIds(Set.of("agent-a"))
                .maxConcurrentDelegations(2)
                .maxTotalDelegations(6)
                .build();
        ChatMode mode = ChatMode.create("m1", "u1", "code-review", "评审", "描述",
                "提示词", "gpt-5.4", "high", null,
                ModeCapabilities.empty(), Instant.now());
        mode.applyOrchestrationPolicy(policy);
        ModeSnapshot frozen = mode.snapshot();

        String json = mapper.writeValueAsString(frozen);
        ModeSnapshot restored = mapper.readValue(json, ModeSnapshot.class);
        assertEquals(policy, restored.getOrchestrationPolicy());
        assertEquals(frozen.snapshotHash(), restored.snapshotHash());
        assertNotEquals(baseline.snapshotHash(), frozen.snapshotHash());

        mode.applyOrchestrationPolicy(OrchestrationPolicy.builder()
                .enabled(true)
                .roleScopeMode(OrchestrationPolicy.RoleScopeMode.ALLOW_LIST)
                .allowedAgentIds(Set.of("agent-a"))
                .maxConcurrentDelegations(2)
                .maxTotalDelegations(6)
                .planExecutionMode(OrchestrationPolicy.PlanExecutionMode.CONFIRM_BEFORE_RUN)
                .build());
        assertNotEquals(frozen.snapshotHash(), mode.snapshot().snapshotHash());

        mode.applyOrchestrationPolicy(OrchestrationPolicy.builder().enabled(false).build());
        assertTrue(frozen.getOrchestrationPolicy().isEnabled());
        assertEquals(Set.of("agent-a"), frozen.getOrchestrationPolicy().getAllowedAgentIds());
    }
}
