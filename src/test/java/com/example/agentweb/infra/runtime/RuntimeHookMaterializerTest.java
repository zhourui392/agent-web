package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.SubAgentBinding;
import com.example.agentweb.domain.subagent.SubAgentHookDefinition;
import com.example.agentweb.support.RealTempDir;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 已发布 command hook 的单次 CODEX_HOME 物化测试。
 *
 * @author alex
 * @since 2026-11-07
 */
class RuntimeHookMaterializerTest {

    @RealTempDir
    Path tempDir;

    @Test
    void createsPrivateHookFilesAndCodexCommandMetadata() throws Exception {
        SubAgentHookDefinition hook = new SubAgentHookDefinition(
                "guard", "PreToolUse", "Bash", 30, "printf 'guard' >/dev/null");
        SubAgentBinding binding = new SubAgentBinding(
                "agent-1", 1, "a".repeat(64), "sub-agent-secret:TEST",
                64000, "Review the change", List.of(hook));
        Path codexHome = tempDir.resolve("codex-home");

        new RuntimeHookMaterializer().materialize(binding, codexHome);

        Path hooksFile = codexHome.resolve("hooks.json");
        JsonNode document = new ObjectMapper().readTree(hooksFile.toFile());
        JsonNode handler = document.path("hooks").path("PreToolUse").get(0)
                .path("hooks").get(0);
        assertEquals("command", handler.path("type").asText());
        assertTrue(handler.path("command").asText().contains("guard.sh"));
        assertEquals(30, handler.path("timeout").asInt());
        assertEquals(PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(hooksFile));
        assertEquals(PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(codexHome.resolve("sub-agent-hooks/guard.sh")));
    }

    @Test
    void shellQuotesHookScriptPathContainingSpaces() throws Exception {
        SubAgentHookDefinition hook = new SubAgentHookDefinition(
                "guard", "PreToolUse", "Bash", 30, "exit 0");
        SubAgentBinding binding = new SubAgentBinding(
                "agent-2", 1, "b".repeat(64), "sub-agent-secret:TEST",
                null, "", List.of(hook));
        Path codexHome = tempDir.resolve("codex home");

        new RuntimeHookMaterializer().materialize(binding, codexHome);

        JsonNode handler = new ObjectMapper().readTree(
                        codexHome.resolve("hooks.json").toFile())
                .path("hooks").path("PreToolUse").get(0).path("hooks").get(0);
        String command = handler.path("command").asText();
        assertTrue(command.startsWith("/bin/sh '"));
        assertTrue(command.endsWith("/guard.sh'"));
    }
}
