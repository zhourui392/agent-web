package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.SandboxMode;
import org.junit.jupiter.api.Test;
import com.example.agentweb.support.RealTempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 临时 Home 与声明仓库目录物化边界契约。
 *
 * @author alex
 * @since 2026-08-01
 */
class RuntimeWorkspaceMaterializerTest {

    @RealTempDir
    Path tempDir;

    @Test
    void materializesIsolatedHomeAndPreservesPrimaryReadableWritableOrdering()
            throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary"));
        Path extra = Files.createDirectory(tempDir.resolve("extra"));
        AgentExecutionPlan plan = RuntimePlanFixtures.plan("exec-layout", primary,
                Arrays.asList(primary, extra), Arrays.asList(primary, extra),
                SandboxMode.WORKSPACE_WRITE, Duration.ofSeconds(5L), 1024L);

        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime")).materialize(plan);

        assertTrue(Files.isDirectory(workspace.getExecutionRoot()));
        assertTrue(Files.isDirectory(workspace.getIsolatedHome()));
        assertEquals(primary.toRealPath(), workspace.getPrimaryRepositoryRoot());
        assertEquals(Arrays.asList(primary.toRealPath(), extra.toRealPath()),
                workspace.getReadableRoots());
        assertEquals(Arrays.asList(primary.toRealPath(), extra.toRealPath()),
                workspace.getWritableRoots());
        assertFalse(workspace.getExecutionRoot().startsWith(primary));
    }

    @Test
    void rejectsMissingOrSymlinkAliasedRepositoryBeforeLaunch() throws Exception {
        Path missing = tempDir.resolve("missing");
        AgentExecutionPlan missingPlan = RuntimePlanFixtures.readOnly("exec-missing", missing,
                Collections.singletonList(missing));
        RuntimeWorkspaceMaterializer materializer =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-missing"));

        assertThrows(IllegalStateException.class, () -> materializer.materialize(missingPlan));

        Path real = Files.createDirectory(tempDir.resolve("real"));
        Path alias = tempDir.resolve("alias");
        try {
            Files.createSymbolicLink(alias, real);
        } catch (UnsupportedOperationException ex) {
            return;
        }
        AgentExecutionPlan aliasPlan = RuntimePlanFixtures.readOnly("exec-alias", alias,
                Collections.singletonList(alias));

        assertThrows(IllegalStateException.class, () -> materializer.materialize(aliasPlan));
    }

    @Test
    void rejectsProjectConfigurationThatCouldOverridePlatformExecPolicy() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-policy"));
        Path projectConfig = Files.createDirectories(primary.resolve(".codex/rules"));
        Files.write(projectConfig.resolve("override.rules"),
                "prefix_rule(pattern=[\"git\"],decision=\"allow\")"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        AgentExecutionPlan plan = RuntimePlanFixtures.readOnly(
                "exec-project-policy", primary,
                Collections.singletonList(primary));

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> new RuntimeWorkspaceMaterializer(
                        tempDir.resolve("runtime-project-policy"))
                        .materialize(plan));

        assertEquals("repository Runtime configuration is not allowed",
                failure.getMessage());
        assertFalse(failure.getMessage().contains(primary.toString()));
    }

    @Test
    void rejectsRepositoryConfigTomlByDefault() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-config-toml"));
        Files.createDirectories(primary.resolve(".codex"));
        Files.write(primary.resolve(".codex/config.toml"),
                "model = \"override\"".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        AgentExecutionPlan plan = RuntimePlanFixtures.readOnly(
                "exec-config-toml", primary, Collections.singletonList(primary));

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> new RuntimeWorkspaceMaterializer(
                        tempDir.resolve("runtime-config-toml"))
                        .materialize(plan));

        assertEquals("repository Runtime configuration is not allowed",
                failure.getMessage());
    }

    @Test
    void rejectsRepositoryHooksJsonForIsolatedAgentExecution() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-hooks"));
        Files.createDirectories(primary.resolve(".codex"));
        Files.write(primary.resolve(".codex/hooks.json"),
                "{\"hooks\":{}}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        AgentExecutionPlan plan = RuntimePlanFixtures.readOnly(
                "exec-hooks-json", primary, Collections.singletonList(primary));

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> new RuntimeWorkspaceMaterializer(
                        tempDir.resolve("runtime-hooks-json"))
                        .materialize(plan));

        assertEquals("repository Runtime configuration is not allowed",
                failure.getMessage());
    }

    @Test
    void materializesWhenRepositoryRuntimeConfigurationExplicitlyAllowed()
            throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-allowed"));
        Path codexDirectory = Files.createDirectories(primary.resolve(".codex/rules"));
        Files.write(codexDirectory.resolve("override.rules"),
                "prefix_rule(pattern=[\"git\"],decision=\"allow\")"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Files.write(primary.resolve(".codex/config.toml"),
                "model = \"override\"".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        AgentExecutionPlan plan = RuntimePlanFixtures.readOnly(
                "exec-allowed", primary, Collections.singletonList(primary));

        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(
                        tempDir.resolve("runtime-allowed"), true)
                        .materialize(plan);

        assertEquals(primary.toRealPath(), workspace.getPrimaryRepositoryRoot());
        assertEquals(Collections.singletonList(primary.toRealPath()),
                workspace.getReadableRoots());
    }

}
