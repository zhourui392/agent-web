package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.RuntimeEvent;
import com.example.agentweb.app.runtime.port.RuntimeSemanticEvent;
import com.example.agentweb.app.runtime.port.RuntimeEventType;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.infra.cli.CodexEventNormalizer;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Codex JSONL 到公共 Runtime Event 的归一化、脱敏与截断契约。
 *
 * <p>事件识别委托给 {@link CodexEventNormalizer}，未识别事件返回 skipped（event=null）。</p>
 *
 * @author alex
 * @since 2026-08-01
 */
class RuntimeEventDecoderTest {

    private static final String SECRET = "decoder-secret-never-visible";

    private final RuntimeEventDecoder decoder = new RuntimeEventDecoder(
            new RuntimeOutputRedactor(),
            com.example.agentweb.domain.runtime.RuntimeCommandPolicy.classify(),
            new CodexEventNormalizer());

    @Test
    void unrecognizedItemCompletedShouldBeSkipped() {
        RuntimeEventDecoder.DecodedEvent decoded = decoder.decode("exec-jsonl", 2L,
                "{\"type\":\"item.completed\",\"credential\":\"" + SECRET + "\"}");

        assertNull(decoded.getEvent());
        assertEquals("", decoded.getProviderEventType());
        assertFalse(decoded.isTurnFailed());
    }

    @Test
    void normalizesOnlyCompletedCodexAgentMessageAsAssistantText() {
        RuntimeEventDecoder.DecodedEvent assistant = decoder.decode(
                "exec-agent", 4L,
                "{\"type\":\"item.completed\",\"item\":{"
                        + "\"type\":\"agent_message\","
                        + "\"text\":\"answer\"}}");
        RuntimeEventDecoder.DecodedEvent technical = decoder.decode(
                "exec-tool", 5L,
                "{\"type\":\"item.completed\",\"item\":{"
                        + "\"type\":\"command_execution\","
                        + "\"aggregated_output\":\"do not render\"}}");

        assertEquals("answer",
                assistant.getEvent().assistantText().get());
        assertFalse(technical.getEvent().assistantText().isPresent());
        assertEquals("agent_chunk", assistant.getEvent()
                .getSemanticEvents().get(0).getEventType());
        assertTrue(technical.getEvent().getSemanticEvents().isEmpty());
    }

    @Test
    void recognizesTurnFailureAndSkipsMalformedProviderOutput() {
        RuntimeEventDecoder.DecodedEvent failed = decoder.decode("exec-failed", 1L,
                "{ \"type\" : \"turn.failed\", \"secret\" : \"" + SECRET + "\" }");
        String oversized = String.join("", Collections.nCopies(
                RuntimeEvent.MAX_SAFE_PAYLOAD_LENGTH + 100, "x"));
        RuntimeEventDecoder.DecodedEvent malformed = decoder.decode("exec-malformed", 3L,
                oversized);

        assertTrue(failed.isTurnFailed());
        assertEquals(RuntimeEventType.DIAGNOSTIC, failed.getEvent().getType());
        assertEquals("turn.failed", failed.getProviderEventType());
        assertNull(malformed.getEvent());
    }

    @Test
    void shouldMapRedactedCommandAndBoundedOutputWhenDecodingCommandLifecycle() {
        // Given
        WorkspaceLayout layout = workspaceLayout();
        RuntimeCapabilityMaterialization capabilities = capabilitiesWithSecret();
        String longOutput = "/home/alex/secret " + SECRET + "\n"
                + String.join("", Collections.nCopies(2100, "x"));

        // When
        RuntimeEventDecoder.DecodedEvent started = decoder.decode(
                "exec-command", 10L,
                "{\"type\":\"item.started\",\"item\":{"
                        + "\"id\":\"item-10\",\"type\":\"command_execution\","
                        + "\"command\":\"./mvnw -q test -Dtoken=" + SECRET + "\","
                        + "\"status\":\"in_progress\"}}",
                capabilities, layout);
        RuntimeEventDecoder.DecodedEvent completed = decoder.decode(
                "exec-command", 11L,
                "{\"type\":\"item.completed\",\"item\":{"
                        + "\"id\":\"item-10\",\"type\":\"command_execution\","
                        + "\"command\":\"./mvnw -q test\","
                        + "\"aggregated_output\":" + json(longOutput) + ","
                        + "\"exit_code\":0,\"status\":\"completed\"}}",
                capabilities, layout);

        // Then
        assertEquals(Arrays.asList("tool_started", "command_started", "test_progress"),
                eventTypes(started));
        assertEquals(Arrays.asList("tool_finished", "command_finished", "test_progress"),
                eventTypes(completed));
        assertEquals("service-a", started.getEvent().getSemanticEvents()
                .get(1).getData().get("repositoryKey"));
        assertEquals("TEST", started.getEvent().getSemanticEvents()
                .get(1).getData().get("commandClass"));
        assertEquals("在仓库 service-a 执行 TEST 类命令",
                started.getEvent().getSemanticEvents()
                        .get(1).getData().get("commandSummary"));
        assertEquals("RUNNING", started.getEvent().getSemanticEvents()
                .get(1).getData().get("status"));
        assertEquals("./mvnw -q test -Dtoken=[REDACTED]",
                started.getEvent().getSemanticEvents()
                        .get(0).getData().get("commandContent"));
        assertEquals("TEST 类命令执行成功（退出码 0）",
                completed.getEvent().getSemanticEvents()
                        .get(1).getData().get("outputSummary"));
        assertEquals("SUCCEEDED", completed.getEvent().getSemanticEvents()
                .get(1).getData().get("status"));
        String outputContent = (String) completed.getEvent().getSemanticEvents()
                .get(0).getData().get("outputContent");
        assertTrue(outputContent.startsWith(
                "/home/alex/secret [REDACTED]\n"));
        assertTrue(outputContent.endsWith("字符，已截断)"));
        assertEquals(Boolean.TRUE, completed.getEvent().getSemanticEvents()
                .get(0).getData().get("outputTruncated"));
        assertFalse(completed.getEvent().getSafePayload().contains("/home/"));
        assertFalse(completed.getEvent().getSafePayload().contains(SECRET));
        assertFalse(completed.getEvent().getSemanticEvents().toString()
                .contains(SECRET));
        capabilities.close();
    }

    @Test
    void mapsMcpAndFileChangesToExactRepositoryRelativeContracts() {
        WorkspaceLayout layout = workspaceLayout();
        RuntimeEventDecoder.DecodedEvent mcp = decoder.decode(
                "exec-mcp", 20L,
                "{\"type\":\"item.completed\",\"item\":{"
                        + "\"id\":\"call-1\",\"type\":\"mcp_tool_call\","
                        + "\"server\":\"repository-query\",\"tool\":\"read_file\","
                        + "\"status\":\"completed\","
                        + "\"result\":{\"content\":[{\"text\":\"/home/private\"}]}}}",
                null, layout);
        RuntimeEventDecoder.DecodedEvent files = decoder.decode(
                "exec-files", 21L,
                "{\"type\":\"item.completed\",\"item\":{"
                        + "\"id\":\"patch-1\",\"type\":\"file_change\","
                        + "\"status\":\"completed\",\"changes\":["
                        + "{\"path\":\"/workspace/platform/service-b/src/B.java\",\"kind\":\"add\"},"
                        + "{\"path\":\"src/A.java\",\"kind\":\"update\"}]}}",
                null, layout);

        assertEquals(Collections.singletonList("tool_finished"), eventTypes(mcp));
        assertFalse(mcp.getEvent().getSafePayload().contains("/home/private"));
        assertEquals(Arrays.asList("file_changed", "file_changed"), eventTypes(files));
        RuntimeSemanticEvent secondary = files.getEvent().getSemanticEvents().get(0);
        assertEquals("platform/service-b", secondary.getData().get("repositoryKey"));
        assertEquals("src/B.java", secondary.getData().get("path"));
        assertEquals("ADDED", secondary.getData().get("changeType"));
        RuntimeSemanticEvent primary = files.getEvent().getSemanticEvents().get(1);
        assertEquals("service-a", primary.getData().get("repositoryKey"));
        assertEquals("src/A.java", primary.getData().get("path"));
    }

    @Test
    void rejectsOutOfScopeFilesWithoutLeakingRawCommand() {
        WorkspaceLayout layout = workspaceLayout();
        RuntimeEventDecoder.DecodedEvent escaped = decoder.decode(
                "exec-files", 30L,
                "{\"type\":\"item.completed\",\"item\":{"
                        + "\"id\":\"patch-2\",\"type\":\"file_change\","
                        + "\"status\":\"completed\",\"changes\":["
                        + "{\"path\":\"/workspace/unselected/secret.txt\","
                        + "\"kind\":\"update\"}]}}",
                null, layout);

        assertTrue(escaped.getEvent().getSemanticEvents().isEmpty());
    }

    @Test
    void antigravity_shouldStreamWhitespaceDeltaDeduplicateResultAndFallbackWhenUnstreamed() {
        com.example.agentweb.infra.cli.AntigravityCliDialect dialect =
                new com.example.agentweb.infra.cli.AntigravityCliDialect();
        RuntimeEventDecoder.DecodedEvent init = decoder.decode(
                "exec-agy-stream", 1L,
                "{\"event\":\"init\",\"conversation_id\":\"c1\"}", null, null, dialect);
        RuntimeEventDecoder.DecodedEvent nl = decoder.decode(
                "exec-agy-stream", 2L,
                "{\"event\":\"step_update\",\"step_update\":"
                        + "{\"step_type\":\"agent_response\",\"state\":\"ACTIVE\",\"text_delta\":\"\\n\"}}",
                null, null, dialect);
        RuntimeEventDecoder.DecodedEvent text = decoder.decode(
                "exec-agy-stream", 3L,
                "{\"event\":\"step_update\",\"step_update\":"
                        + "{\"step_type\":\"agent_response\",\"state\":\"DONE\",\"text_delta\":\"hi\"}}",
                null, null, dialect);
        RuntimeEventDecoder.DecodedEvent resultDup = decoder.decode(
                "exec-agy-stream", 4L,
                "{\"event\":\"result\",\"result\":{\"status\":\"SUCCESS\",\"response\":\"\\nhi\"}}",
                null, null, dialect);
        RuntimeEventDecoder.DecodedEvent resultFallback = decoder.decode(
                "exec-agy-fallback", 1L,
                "{\"event\":\"result\",\"result\":{\"status\":\"SUCCESS\",\"response\":\"only\"}}",
                null, null, dialect);
        RuntimeEventDecoder.DecodedEvent resultError = decoder.decode(
                "exec-agy-err", 1L,
                "{\"event\":\"result\",\"result\":{\"status\":\"ERROR\",\"error\":\"boom\"}}",
                null, null, dialect);

        assertEquals("init", init.getProviderEventType());
        assertEquals("provider_session", init.getEvent().getSemanticEvents().get(0).getEventType());
        assertEquals("c1", init.getEvent().getSemanticEvents().get(0).getData().get("sessionId"));
        assertFalse(init.getEvent().assistantChunk().isPresent());
        assertEquals("\n", nl.getEvent().getSemanticEvents().get(0).getData().get("content"));
        assertEquals("\n", nl.getEvent().assistantChunk().get());
        assertFalse(nl.getEvent().assistantText().isPresent());
        assertEquals("hi", text.getEvent().assistantText().get());
        assertEquals("hi", text.getEvent().assistantChunk().get());
        assertTrue(resultDup.getEvent().getSemanticEvents().isEmpty());
        assertEquals("only", resultFallback.getEvent().assistantText().get());
        assertEquals(RuntimeEventType.DIAGNOSTIC, resultError.getEvent().getType());
        assertTrue(resultError.isTurnFailed());
    }

    @Test
    void antigravity_shouldFailTurnWhenHeadlessDeniedActionsLeaveOutputEmpty() {
        com.example.agentweb.infra.cli.AntigravityCliDialect dialect =
                new com.example.agentweb.infra.cli.AntigravityCliDialect();

        RuntimeEventDecoder.DecodedEvent denied = decoder.decode(
                "exec-agy-denied", 1L,
                "{\"event\":\"result\",\"result\":{\"status\":\"SUCCESS\",\"response\":\"\","
                        + "\"denied_actions\":[{\"action\":\"command\",\"display_name\":\"Bash\"}]}}",
                null, null, dialect);

        assertEquals(RuntimeEventType.DIAGNOSTIC, denied.getEvent().getType());
        assertTrue(denied.isTurnFailed());
        assertTrue(denied.getEvent().getSafePayload().contains("Bash"));
    }

    @Test
    void antigravity_shouldEmitSeparateToolLifecycleEventsAndRedactSecrets() {
        com.example.agentweb.infra.cli.AntigravityCliDialect dialect =
                new com.example.agentweb.infra.cli.AntigravityCliDialect();
        RuntimeCapabilityMaterialization capabilities = capabilitiesWithSecret();

        RuntimeEventDecoder.DecodedEvent active = decoder.decode(
                "exec-agy-tool", 1L,
                "{\"event\":\"step_update\",\"step_update\":{\"step_index\":3,"
                        + "\"state\":\"ACTIVE\",\"step_type\":\"tool\",\"tool_name\":\"run_command\","
                        + "\"tool_info\":{\"name\":\"run_command\","
                        + "\"parameters\":{\"CommandLine\":\"echo " + SECRET + "\"}}}}",
                capabilities, workspaceLayout(), dialect);
        RuntimeEventDecoder.DecodedEvent done = decoder.decode(
                "exec-agy-tool", 2L,
                "{\"event\":\"step_update\",\"step_update\":{\"step_index\":3,"
                        + "\"state\":\"DONE\",\"step_type\":\"tool\",\"tool_name\":\"run_command\","
                        + "\"duration_seconds\":0.2,\"tool_info\":{\"name\":\"run_command\","
                        + "\"output\":\"out " + SECRET + "\"}}}",
                capabilities, workspaceLayout(), dialect);

        assertEquals(Arrays.asList("tool_started", "command_started"), eventTypes(active));
        assertEquals(Arrays.asList("tool_finished"), eventTypes(done));
        String commandContent = (String) active.getEvent().getSemanticEvents()
                .get(0).getData().get("commandContent");
        String outputContent = (String) done.getEvent().getSemanticEvents()
                .get(0).getData().get("outputContent");
        assertFalse(commandContent.contains(SECRET));
        assertFalse(outputContent.contains(SECRET));
    }

    private List<String> eventTypes(RuntimeEventDecoder.DecodedEvent decoded) {
        java.util.ArrayList<String> types = new java.util.ArrayList<String>();
        for (RuntimeSemanticEvent event : decoded.getEvent().getSemanticEvents()) {
            types.add(event.getEventType());
        }
        return types;
    }

    private WorkspaceLayout workspaceLayout() {
        return new WorkspaceLayout(
                "/workspace", "/workspace/service-a",
                Arrays.asList("/workspace/service-a", "/workspace/platform/service-b"),
                Arrays.asList("/workspace/service-a", "/workspace/platform/service-b"),
                SandboxMode.WORKSPACE_WRITE);
    }

    private RuntimeCapabilityMaterialization capabilitiesWithSecret() {
        java.util.Map<String, char[]> secrets =
                new java.util.LinkedHashMap<String, char[]>();
        secrets.put("RUNTIME_TOKEN", SECRET.toCharArray());
        return new RuntimeCapabilityMaterialization(
                "a".repeat(64),
                Collections.<RuntimeCapabilityMaterialization.MaterializedSkill>emptyList(),
                Collections.<RuntimeCapabilityMaterialization.MaterializedMcpServer>emptyList(),
                secrets);
    }

    private String json(String value) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
