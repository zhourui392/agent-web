package com.example.agentweb.infra.runtime.profile;

import com.example.agentweb.app.runtime.port.AgentRuntimeSurface;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.runtime.RunMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Runtime Profile local-file loading and optional CLI credential tests.
 *
 * @author alex
 * @since 2026-08-07
 */
class AgentRuntimeProfileFileLoaderTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldRejectRemovedClaudeProfile() throws Exception {
        Path file = tempDir.resolve("secrets.properties");
        Files.writeString(file, "agent.runtime.profiles.claude.agent-type=CLAUDE\n"
                + "agent.runtime.profiles.claude.endpoint=https://api.example\n"
                + "agent.runtime.profiles.claude.default-model=claude\n"
                + "agent.runtime.profiles.claude.default-reasoning-effort=medium\n"
                + "agent.runtime.profiles.claude.supported-surfaces=CHAT\n"
                + "agent.runtime.profiles.claude.supported-run-modes=DISCUSS_READ_ONLY\n");
        try {
            Files.setPosixFilePermissions(file,
                    Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException ignored) {
            // Windows has no POSIX permission model.
        }

        assertThrows(IllegalArgumentException.class,
                () -> AgentRuntimeProfileFileLoader.load(file));
    }

    @Test
    void shouldLoadProfileWithoutEndpointAndInheritCliDefault() throws Exception {
        Path file = tempDir.resolve("secrets.properties");
        Files.writeString(file, "agent.runtime.profiles.codex.agent-type=CODEX\n"
                + "agent.runtime.profiles.codex.default-model=gpt-5.6-sol\n"
                + "agent.runtime.profiles.codex.default-reasoning-effort=high\n"
                + "agent.runtime.profiles.codex.supported-surfaces=CHAT,WORKBENCH\n"
                + "agent.runtime.profiles.codex.supported-run-modes=DISCUSS_READ_ONLY\n"
                + "agent.runtime.profiles.retired.agent-type=CODEX\n"
                + "agent.runtime.profiles.retired.supported-surfaces=WORKBENCH\n");
        try {
            Files.setPosixFilePermissions(file,
                    Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException ignored) {
            // Windows has no POSIX permission model.
        }

        AgentRuntimeProfileCatalog catalog = AgentRuntimeProfileFileLoader.load(file);
        AgentRuntimeProfile profile = catalog.select(AgentType.CODEX, AgentRuntimeSurface.CHAT,
                        RunMode.DISCUSS_READ_ONLY, null, null, null);

        assertNull(catalog.byId("retired"));
        assertNull(profile.getEndpoint());
        assertNull(profile.getApiKey());
        assertEquals("gpt-5.6-sol", profile.getDefaultModel());
        assertEquals("high", profile.getDefaultReasoningEffort());
    }
}
