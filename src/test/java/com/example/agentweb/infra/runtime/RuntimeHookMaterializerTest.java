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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 已发布 command hook 的单次 CODEX_HOME 物化测试。
 *
 * @author zhourui
 * @since 2026-11-07
 */
class RuntimeHookMaterializerTest {

    private static final int HASH_LENGTH = 64;
    private static final int CONTEXT_WINDOW = 64000;
    private static final int HOOK_TIMEOUT = 30;

    @RealTempDir
    Path tempDir;

    @Test
    void createsPrivateHookFilesAndCodexCommandMetadata() throws Exception {
        SubAgentHookDefinition hook = new SubAgentHookDefinition(
                "guard", "PreToolUse", "Bash", HOOK_TIMEOUT, "printf 'guard' >/dev/null");
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId("agent-1")
                .revision(1)
                .configurationHash("a".repeat(HASH_LENGTH))
                .credentialReference("sub-agent-secret:TEST")
                .contextWindowTokens(CONTEXT_WINDOW)
                .developerInstructions("Review the change")
                .hooks(List.of(hook))
                .build();
        Path codexHome = tempDir.resolve("codex-home");

        new RuntimeHookMaterializer().materialize(binding, codexHome);

        Path hooksFile = codexHome.resolve("hooks.json");
        JsonNode document = new ObjectMapper().readTree(hooksFile.toFile());
        JsonNode handler = document.path("hooks").path("PreToolUse").get(0)
                .path("hooks").get(0);
        assertEquals("command", handler.path("type").asText());
        assertTrue(handler.path("command").asText().contains("guard.sh"));
        assertEquals(HOOK_TIMEOUT, handler.path("timeout").asInt());
        assertEquals(PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(hooksFile));
        assertEquals(PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(codexHome.resolve("sub-agent-hooks/guard.sh")));
    }

    @Test
    void shellQuotesHookScriptPathContainingSpaces() throws Exception {
        SubAgentHookDefinition hook = new SubAgentHookDefinition(
                "guard", "PreToolUse", "Bash", HOOK_TIMEOUT, "exit 0");
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId("agent-2")
                .revision(1)
                .configurationHash("b".repeat(HASH_LENGTH))
                .credentialReference("sub-agent-secret:TEST")
                .hooks(List.of(hook))
                .build();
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
