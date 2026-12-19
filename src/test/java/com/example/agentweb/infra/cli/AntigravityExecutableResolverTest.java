package com.example.agentweb.infra.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link AntigravityExecutableResolver} 可执行文件回退探测单元测试。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class AntigravityExecutableResolverTest {

    @TempDir
    Path tempDir;

    @Test
    void resolveExecutable_shouldFallbackToGeminiBinWhenMissingFromPath() throws Exception {
        Path binDir = Files.createDirectories(tempDir.resolve(".gemini/bin"));
        Path agy = createExecutable(binDir.resolve("agy"));

        String resolved = AntigravityExecutableResolver.resolveExecutable(
                "agy", tempDir.resolve("empty-path").toString(), tempDir, Collections.emptyList());

        assertEquals(agy.toAbsolutePath().toString(), resolved);
    }

    @Test
    void resolveExecutable_shouldKeepBareNameWhenPresentOnPath() throws Exception {
        Path pathDir = Files.createDirectories(tempDir.resolve("path-bin"));
        createExecutable(pathDir.resolve("agy"));
        Path geminiBin = Files.createDirectories(tempDir.resolve(".gemini/bin"));
        createExecutable(geminiBin.resolve("agy"));

        String resolved = AntigravityExecutableResolver.resolveExecutable(
                "agy", pathDir.toString(), tempDir, Collections.emptyList());

        assertEquals("agy", resolved);
    }

    @Test
    void resolveExecutable_shouldLeaveExplicitPathsUntouched() {
        String resolved = AntigravityExecutableResolver.resolveExecutable(
                "/custom/bin/agy", "", tempDir, Collections.emptyList());

        assertEquals("/custom/bin/agy", resolved);
    }

    @Test
    void resolveExecutable_shouldUsePlatformCandidateWhenHomeLocationsMissing() throws Exception {
        Path appHelper = createExecutable(tempDir.resolve("Helpers/agy"));

        String resolved = AntigravityExecutableResolver.resolveExecutable(
                "agy", "", tempDir.resolve("no-home"), Collections.singletonList(appHelper));

        assertEquals(appHelper.toAbsolutePath().toString(), resolved);
    }

    private Path createExecutable(Path path) throws Exception {
        Files.createDirectories(path.getParent());
        Files.writeString(path, "#!/bin/sh\necho ok\n");
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
        return path;
    }
}
