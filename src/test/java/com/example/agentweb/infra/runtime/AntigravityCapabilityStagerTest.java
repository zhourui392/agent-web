package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.WorkflowMcpBinding;
import com.example.agentweb.domain.capability.McpTransport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link AntigravityCapabilityStager} Skill/MCP 隔离暂存与无明文秘密落盘单元测试。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class AntigravityCapabilityStagerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    @Test
    void stage_shouldReturnEmptyWhenNoCapabilities() throws Exception {
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace = workspace();
        RuntimeCapabilityMaterialization empty = RuntimeCapabilityMaterialization.empty("hash-empty");

        AntigravityCapabilityStager.StagedCapabilities staged =
                new AntigravityCapabilityStager().stage(workspace, empty);

        assertNull(staged.getAdditionalDir());
        assertEquals("", staged.getPromptPrefix());
        assertEquals("hello", staged.prependTo("hello"));
    }

    @Test
    void stage_shouldCopySkillsAndWriteSecretlessMcpConfig() throws Exception {
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace = workspace();
        Path skillDir = Files.createDirectories(tempDir.resolve("src-skill"));
        Files.createDirectories(skillDir.resolve("references"));
        Path entry = Files.writeString(skillDir.resolve("SKILL.md"), "# Java TDD", StandardCharsets.UTF_8);
        Files.writeString(skillDir.resolve("references/guide.md"), "rules", StandardCharsets.UTF_8);

        RuntimeCapabilityMaterialization.MaterializedSkill skill =
                new RuntimeCapabilityMaterialization.MaterializedSkill("java-tdd", "1.0.0", entry);
        RuntimeCapabilityMaterialization.MaterializedMcpServer stdio =
                new RuntimeCapabilityMaterialization.MaterializedMcpServer(
                        "local-fs", "1.0.0", McpTransport.STDIO,
                        List.of("node", "server.mjs"), "/work", "",
                        List.of("FS_TOKEN"), true, 10, 30,
                        Collections.emptyList(), Collections.emptyList());
        RuntimeCapabilityMaterialization.MaterializedMcpServer http =
                new RuntimeCapabilityMaterialization.MaterializedMcpServer(
                        "remote-api", "1.0.0", McpTransport.STREAMABLE_HTTP,
                        Collections.emptyList(), "", "https://example.com/mcp",
                        List.of("API_TOKEN"), true, 10, 30,
                        Collections.emptyList(), Collections.emptyList());
        Map<String, char[]> secrets = new LinkedHashMap<>();
        secrets.put("FS_TOKEN", "super-secret-fs-value".toCharArray());
        secrets.put("API_TOKEN", "super-secret-api-value".toCharArray());
        RuntimeCapabilityMaterialization caps = new RuntimeCapabilityMaterialization(
                "hash-1", Collections.singletonList(skill), Arrays.asList(stdio, http), secrets);

        AntigravityCapabilityStager.StagedCapabilities staged =
                new AntigravityCapabilityStager().stage(workspace, caps);

        Path stageRoot = Path.of(staged.getAdditionalDir());
        assertTrue(Files.isRegularFile(stageRoot.resolve(".agents/skills/java-tdd/SKILL.md")));
        assertTrue(Files.isRegularFile(stageRoot.resolve(".agents/skills/java-tdd/references/guide.md")));
        assertTrue(staged.getPromptPrefix().contains("<materialized_skills>"));
        assertTrue(staged.getPromptPrefix().contains("java-tdd@1.0.0"));

        String configText = Files.readString(stageRoot.resolve(".agents/mcp_config.json"), StandardCharsets.UTF_8);
        assertFalse(configText.contains("super-secret-fs-value"));
        assertFalse(configText.contains("super-secret-api-value"));
        JsonNode root = MAPPER.readTree(configText);
        assertEquals("node", root.path("mcpServers").path("local-fs").path("command").asText());
        assertEquals("server.mjs", root.path("mcpServers").path("local-fs").path("args").get(0).asText());
        assertEquals("/work", root.path("mcpServers").path("local-fs").path("cwd").asText());
        assertEquals("https://example.com/mcp", root.path("mcpServers").path("remote-api").path("serverUrl").asText());
    }

    @Test
    void stage_shouldWriteWorkflowMcpConfigWithBearerHeaderEvenWhenCapabilitiesEmpty() throws Exception {
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace = workspace();
        RuntimeCapabilityMaterialization empty = RuntimeCapabilityMaterialization.empty("hash-empty");
        WorkflowMcpBinding wfBinding = new WorkflowMcpBinding(WorkflowMcpBinding.Spec.builder()
                .endpoint("http://127.0.0.1:18092/internal/mcp/workflow")
                .token("wf-loopback-token")
                .build());

        AntigravityCapabilityStager.StagedCapabilities staged =
                new AntigravityCapabilityStager().stage(workspace, empty, wfBinding);

        assertTrue(staged.getAdditionalDir() != null);
        Path configFile = Path.of(staged.getAdditionalDir()).resolve(".agents/mcp_config.json");
        assertTrue(Files.isRegularFile(configFile));
        JsonNode wfNode = MAPPER.readTree(Files.readString(configFile, StandardCharsets.UTF_8))
                .path("mcpServers").path("agent_workflow");
        assertEquals("http://127.0.0.1:18092/internal/mcp/workflow", wfNode.path("url").asText());
        assertEquals("http://127.0.0.1:18092/internal/mcp/workflow", wfNode.path("serverUrl").asText());
        assertEquals("Bearer wf-loopback-token", wfNode.path("headers").path("Authorization").asText());
    }

    private RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace() throws Exception {
        Path realTemp = tempDir.toRealPath();
        Path primary = Files.createDirectories(realTemp.resolve("primary"));
        RuntimeWorkspaceMaterializer materializer = new RuntimeWorkspaceMaterializer(realTemp.resolve("runtime"));
        return materializer.materialize(RuntimePlanFixtures.readOnly(
                "exec-stage-1", primary, Collections.singletonList(primary)));
    }
}
