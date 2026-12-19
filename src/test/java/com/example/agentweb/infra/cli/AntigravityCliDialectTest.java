package com.example.agentweb.infra.cli;

import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.config.cli.AgentCliProperties;
import com.example.agentweb.domain.shared.AgentType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link AntigravityCliDialect} 命令拼装、stdin 编码与会话抽取单元测试。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class AntigravityCliDialectTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private AntigravityCliDialect dialect;
    private AgentCliProperties.Client config;

    @BeforeEach
    void setUp() {
        dialect = new AntigravityCliDialect();
        config = new AgentCliProperties.Client();
        config.setExec("agy");
    }

    @Test
    void metadata_shouldExposeAntigravityEnvironmentKeys() {
        assertEquals(AgentType.ANTIGRAVITY, dialect.type());
        assertEquals("GEMINI_API_KEY", dialect.credentialEnvironmentVariable());
        assertEquals("GOOGLE_GEMINI_BASE_URL", dialect.endpointEnvironmentVariable());
    }

    @Test
    void buildCommand_streamJsonWithAllOptions_shouldIncludeExpectedFlags() {
        config.setModel("default-model");
        config.setSandboxBypass(false);
        config.setExtraArgs(Arrays.asList("--print-timeout", "10m"));
        BuildContext ctx = BuildContext.builder()
                .config(config)
                .userMessage("hi")
                .resumeId("conv-42")
                .model("gemini-4-neon-high")
                .reasoningEffort("high")
                .sandboxMode(SandboxMode.READ_ONLY)
                .explicitApiKey(true)
                .additionalDirs(Arrays.asList("/extra/a", "/extra/b"))
                .build();

        List<String> cmd = dialect.buildCommand(ctx);

        assertEquals(Arrays.asList(
                "agy",
                "--input-format", "stream-json",
                "--output-format", "stream-json",
                "--disable-slash-commands",
                "--conversation", "conv-42",
                "--model", "gemini-4-neon-high",
                "--effort", "high",
                "--mode", "plan",
                "--sandbox",
                "--settings", "{\"modelProvider\":\"gemini\"}",
                "--add-dir", "/extra/a",
                "--add-dir", "/extra/b",
                "--print-timeout", "10m"
        ), cmd);
    }

    @Test
    void buildCommand_withoutExplicitApiKey_shouldNotSetGeminiProviderSettings() {
        config.setSandboxBypass(true);
        BuildContext ctx = BuildContext.builder()
                .config(config)
                .userMessage("hi")
                .explicitApiKey(false)
                .build();

        List<String> cmd = dialect.buildCommand(ctx);

        assertTrue(cmd.contains("--dangerously-skip-permissions"));
        assertFalse(cmd.contains("--settings"));
        assertFalse(cmd.contains("--mode"));
    }

    @Test
    void buildCommand_withSandboxBypassOverride_shouldPassDangerouslySkipPermissions() {
        config.setSandboxBypass(false);
        BuildContext ctx = BuildContext.builder()
                .config(config)
                .userMessage("hi")
                .sandboxMode(SandboxMode.READ_ONLY)
                .sandboxBypassOverride(true)
                .build();

        List<String> cmd = dialect.buildCommand(ctx);

        assertTrue(cmd.contains("--dangerously-skip-permissions"));
        assertFalse(cmd.contains("--mode"));
        assertFalse(cmd.contains("--sandbox"));
    }

    @Test
    void buildCommand_templateArgs_shouldRenderMessageAndSkipStreamJsonStdin() {
        config.setArgs(Arrays.asList("-p", "${MESSAGE}"));
        BuildContext ctx = BuildContext.builder()
                .config(config)
                .userMessage("hello")
                .build();

        List<String> cmd = dialect.buildCommand(ctx);

        assertEquals(Arrays.asList("agy", "-p", "hello"), cmd);
        assertEquals("hello", dialect.formatStdinInput("hello", config));
        assertFalse(dialect.requiresStdinTrailingNewline(config));
    }

    @Test
    void buildCommand_missingExec_shouldThrow() {
        config.setExec("   ");
        BuildContext ctx = BuildContext.builder().config(config).userMessage("hi").build();

        assertThrows(IllegalStateException.class, () -> dialect.buildCommand(ctx));
    }

    @Test
    void formatStdinInput_streamJson_shouldEncodeUserEventJson() throws Exception {
        String encoded = dialect.formatStdinInput("hello\nworld", config);

        JsonNode json = MAPPER.readTree(encoded);
        assertEquals("user", json.path("event").asText());
        assertEquals("hello\nworld", json.path("message").path("content").asText());
        assertFalse(encoded.contains("\n"));
        assertTrue(dialect.requiresStdinTrailingNewline(config));
    }

    @Test
    void extractResumeId_shouldAcceptInitAndResultButIgnoreStepUpdateSubagentId() {
        assertEquals("init-id", dialect.extractResumeId(
                "{\"event\":\"init\",\"conversation_id\":\"init-id\"}"));
        assertEquals("res-id", dialect.extractResumeId(
                "{\"event\":\"result\",\"result\":{\"conversation_id\":\"res-id\"}}"));
        assertNull(dialect.extractResumeId(
                "{\"event\":\"step_update\",\"step_update\":{\"subagent_info\":"
                        + "{\"subagents\":[{\"conversation_id\":\"sub-id\"}]}}}"));
        assertNull(dialect.extractResumeId("invalid json"));
    }

    @Test
    void isTurnEnd_shouldMatchOnlyResultEvent() {
        assertTrue(dialect.isTurnEnd(
                "{\"event\":\"result\",\"result\":{\"status\":\"SUCCESS\"}}"));
        assertFalse(dialect.isTurnEnd(
                "{\"event\":\"init\",\"conversation_id\":\"c1\"}"));
        assertFalse(dialect.isTurnEnd(
                "{\"event\":\"step_update\",\"step_update\":{\"text_delta\":\"result\"}}"));
        assertFalse(dialect.isTurnEnd("not json"));
    }
}
