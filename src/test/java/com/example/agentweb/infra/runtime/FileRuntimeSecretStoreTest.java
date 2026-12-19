package com.example.agentweb.infra.runtime;

import com.example.agentweb.support.RealTempDir;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 子 agent Key 版本写入、读取和文件权限测试。
 *
 * @author alex
 * @since 2026-11-07
 */
class FileRuntimeSecretStoreTest {

    @RealTempDir
    Path tempDir;

    @Test
    void writesVersionedSecretAndRestrictsFilePermissions() throws Exception {
        Path directory = tempDir.resolve("secrets");
        Path file = directory.resolve("secrets.properties");
        FileRuntimeSecretStore store = new FileRuntimeSecretStore(
                new MockEnvironment(), file);

        String reference = store.write("sk-test-version-1");

        assertTrue(reference.startsWith(FileRuntimeSecretStore.SUB_AGENT_REFERENCE_PREFIX));
        assertEquals("sk-test-version-1", new String(store.resolve(reference)));
        assertEquals(PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(file));
        Path lock = directory.resolve("secrets.properties.lock");
        assertEquals(PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(lock));
        assertEquals(PosixFilePermissions.fromString("rwx------"),
                Files.getPosixFilePermissions(directory));
    }

    @Test
    void rejectsInvalidKeyWithoutCreatingSecretFile() {
        Path file = tempDir.resolve("secrets").resolve("secrets.properties");
        FileRuntimeSecretStore store = new FileRuntimeSecretStore(
                new MockEnvironment(), file);

        assertThrows(IllegalArgumentException.class, () -> store.write("short key"));
    }

    @Test
    void resolvesExplicitEnvironmentReferencesForMcpSecrets() {
        FileRuntimeSecretStore store = new FileRuntimeSecretStore(
                new MockEnvironment().withProperty("MCP_TOKEN", "mcp-secret"),
                tempDir.resolve("secrets.properties"));

        assertEquals("mcp-secret", new String(
                store.resolve("environment:MCP_TOKEN")));
    }
}
