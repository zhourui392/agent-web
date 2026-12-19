package com.example.agentweb.infra.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link AntigravityEventNormalizer} 单元测试。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class AntigravityEventNormalizerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final AntigravityEventNormalizer normalizer = new AntigravityEventNormalizer();

    @Test
    void init_shouldEmitSystemInitWithSessionId() throws Exception {
        String line = "{\"event\":\"init\",\"conversation_id\":\"conv-1\","
                + "\"init\":{\"cwd\":\"/work\"}}";

        List<String> out = normalizer.normalize(line);

        assertEquals(1, out.size());
        JsonNode json = MAPPER.readTree(out.get(0));
        assertEquals("system", json.path("type").asText());
        assertEquals("init", json.path("subtype").asText());
        assertEquals("conv-1", json.path("session_id").asText());
    }

    @Test
    void agentResponse_shouldPreserveWhitespaceOnlyDelta() throws Exception {
        String newline = "{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_type\":\"agent_response\",\"state\":\"ACTIVE\",\"text_delta\":\"\\n\"}}";
        String chunk = "{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_type\":\"agent_response\",\"state\":\"DONE\",\"text_delta\":\"hello\"}}";

        List<String> nlOut = normalizer.normalize(newline);
        List<String> textOut = normalizer.normalize(chunk);

        assertEquals(1, nlOut.size());
        assertEquals("\n", MAPPER.readTree(nlOut.get(0))
                .path("event").path("delta").path("text").asText());
        assertEquals(1, textOut.size());
        assertEquals("hello", MAPPER.readTree(textOut.get(0))
                .path("event").path("delta").path("text").asText());
    }

    @Test
    void toolActiveAndDone_shouldEmitToolUseAndToolResult() throws Exception {
        String active = "{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":4,\"state\":\"ACTIVE\",\"step_type\":\"tool\","
                + "\"tool_name\":\"run_command\","
                + "\"tool_info\":{\"name\":\"run_command\","
                + "\"parameters\":{\"CommandLine\":\"echo hi\"}}}}";
        String done = "{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":4,\"state\":\"DONE\",\"step_type\":\"tool\","
                + "\"tool_name\":\"run_command\",\"duration_seconds\":0.25,"
                + "\"tool_info\":{\"name\":\"run_command\",\"output\":\"hi\\n\"}}}";

        List<String> startOut = normalizer.normalize(active);
        List<String> doneOut = normalizer.normalize(done);

        assertEquals(2, startOut.size());
        JsonNode startJson = MAPPER.readTree(startOut.get(0));
        assertEquals("step-4", startJson.path("event").path("content_block").path("id").asText());
        assertEquals("run_command",
                startJson.path("event").path("content_block").path("name").asText());
        assertTrue(MAPPER.readTree(startOut.get(1))
                .path("event").path("delta").path("partial_json").asText().contains("echo hi"));

        assertEquals(1, doneOut.size());
        JsonNode block = MAPPER.readTree(doneOut.get(0)).path("message").path("content").get(0);
        assertEquals("step-4", block.path("tool_use_id").asText());
        assertEquals("SUCCEEDED", block.path("status").asText());
        assertFalse(block.path("is_error").asBoolean());
        assertEquals("hi\n", block.path("content").asText());
        assertEquals(250L, block.path("durationMs").asLong());
    }

    @Test
    void toolError_shouldMarkFailedAndExtractErrorMessage() throws Exception {
        String failed = "{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":5,\"state\":\"DONE\",\"step_type\":\"tool\","
                + "\"tool_name\":\"read_file\","
                + "\"tool_info\":{\"id\":\"call-5\",\"name\":\"read_file\","
                + "\"error\":{\"type\":\"IO\",\"message\":\"not found\"}}}}";

        List<String> out = normalizer.normalize(failed);

        assertEquals(1, out.size());
        JsonNode block = MAPPER.readTree(out.get(0)).path("message").path("content").get(0);
        assertEquals("call-5", block.path("tool_use_id").asText());
        assertEquals("FAILED", block.path("status").asText());
        assertTrue(block.path("is_error").asBoolean());
        assertEquals("not found", block.path("content").asText());
    }

    @Test
    void resultSuccessAndError_shouldMapCorrectSubtypeAndMessage() throws Exception {
        String ok = "{\"event\":\"result\",\"result\":{\"status\":\"SUCCESS\","
                + "\"response\":\"final answer\",\"usage\":{\"total_tokens\":42}}}";
        String err = "{\"event\":\"result\",\"result\":{\"status\":\"CANCELED\","
                + "\"error\":\"stopped by user\"}}";

        JsonNode okJson = MAPPER.readTree(normalizer.normalize(ok).get(0));
        assertEquals("result", okJson.path("type").asText());
        assertEquals("success", okJson.path("subtype").asText());
        assertEquals("final answer", okJson.path("result").asText());
        assertEquals(42, okJson.path("usage").path("total_tokens").asInt());

        JsonNode errJson = MAPPER.readTree(normalizer.normalize(err).get(0));
        assertEquals("result", errJson.path("type").asText());
        assertEquals("error", errJson.path("subtype").asText());
        assertEquals("stopped by user", errJson.path("error").path("message").asText());
        assertEquals("stopped by user", errJson.path("result").asText());
    }

    @Test
    void ignoredAndMalformedLines_shouldReturnEmpty() {
        assertTrue(normalizer.normalize(null).isEmpty());
        assertTrue(normalizer.normalize("   ").isEmpty());
        assertTrue(normalizer.normalize("not-json").isEmpty());
        assertTrue(normalizer.normalize(
                "{\"event\":\"step_update\",\"step_update\":{\"step_type\":\"checkpoint\"}}")
                .isEmpty());
        assertTrue(normalizer.normalize(
                "{\"event\":\"step_update\",\"step_update\":{\"step_type\":\"user_input\"}}")
                .isEmpty());
    }
}
