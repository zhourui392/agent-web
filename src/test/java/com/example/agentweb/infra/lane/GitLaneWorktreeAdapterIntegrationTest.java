package com.example.agentweb.infra.lane;

import com.example.agentweb.app.lane.LaneModels.LaneMergeToBaseResult;
import com.example.agentweb.app.lane.LaneModels.SecondaryUnitWorktree;
import com.example.agentweb.app.lane.LaneModels.UnitMergeResult;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway.AllocateUnitCommand;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway.CleanupUnitCommand;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway.IntegrateUnitCommand;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway.LaneRepoTarget;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway.ProvisionLaneWorktreesCommand;
import com.example.agentweb.domain.lane.LaneRepoWorktree;
import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.domain.lane.LaneWorkspace.ReserveSpec;
import com.example.agentweb.infra.git.GitProcessEnvCustomizer;
import com.example.agentweb.infra.git.LocalWorktreeFileGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Real Git integration tests for {@link GitLaneWorktreeAdapter} covering T4 multi-repo
 * provisioning, env merge-write, rollback, secondary unit worktrees, and local no-push merges.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Tag("git-integration")
class GitLaneWorktreeAdapterIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-20T03:00:00Z");

    @TempDir
    Path tempDir;

    private Path realTemp;
    private Path worktreeRoot;
    private LaneGitCommandRunner runner;
    private GitLaneWorktreeAdapter adapter;

    @BeforeEach
    void setUp() throws IOException {
        realTemp = tempDir.toRealPath();
        worktreeRoot = realTemp.resolve("lanes");
        LaneWorktreeProperties props = new LaneWorktreeProperties();
        props.setWorktreeRoot(worktreeRoot.toString());
        GitProcessEnvCustomizer customizer = mock(GitProcessEnvCustomizer.class);
        runner = new LaneGitCommandRunner(customizer);
        adapter = new GitLaneWorktreeAdapter(
                props, new EnvTemplateRenderer(), new LocalWorktreeFileGateway(),
                customizer, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void t4ProvisionsMultiRepoLaneWritesEnvAndIsolatesSecondaryUnitTree() throws Exception {
        Path orderRepo = initRepo("order-repo", "master");
        Path webRepo = initRepo("web-repo", "master");
        Files.writeString(webRepo.resolve(".env.local"), "KEEP_ME=yes\n", StandardCharsets.UTF_8);
        execGit(webRepo, List.of("add", ".env.local"));
        execGit(webRepo, List.of("commit", "-m", "add base env"));

        LaneServiceProfile webProfile = LaneServiceProfile.builder()
                .serviceId("web").displayName("Web").kind("frontend").repoPath(webRepo.toString())
                .baseBranch("master").portBase(8005).envFile(".env.local")
                .envTemplates(Map.of(
                        "APP_VIBE_TAG", "{tag}",
                        "VITE_ORDER_URL", "http://127.0.0.1:{port:order}",
                        "VITE_PORT", "{port}"))
                .createdAt(NOW).updatedAt(NOW).build();

        Map<String, Integer> ports = Map.of("order", 9202, "web", 8015);
        LaneWorkspace lane = LaneWorkspace.reserve(
                new ReserveSpec("lane-t4", "plan-t4", "u1", "feat-t4", 1, ports), NOW);
        List<LaneRepoWorktree> provisioned = adapter.provisionLaneWorktrees(new ProvisionLaneWorktreesCommand(
                lane,
                List.of(
                        new LaneRepoTarget("order", orderRepo.toString(), "master", null, 9202),
                        new LaneRepoTarget("web", webRepo.toString(), "master", webProfile, 8015)),
                ports));
        lane.activate(provisioned, ports, NOW);

        LaneRepoWorktree webWt = lane.findRepo("web").orElseThrow();
        String envContent = Files.readString(Path.of(webWt.getEnvFileWritten()), StandardCharsets.UTF_8);
        assertTrue(envContent.contains("KEEP_ME=yes"));
        assertTrue(envContent.contains("APP_VIBE_TAG=vv-feat-t4"));
        assertTrue(envContent.contains("VITE_ORDER_URL=http://127.0.0.1:9202"));
        assertTrue(envContent.contains("VITE_PORT=8015"));

        // Secondary unit worktree branches from Lane HEAD and merges back to Lane ONLY.
        LaneRepoWorktree orderWt = lane.findRepo("order").orElseThrow();
        SecondaryUnitWorktree unit = adapter.allocateSecondaryUnitWorktree(
                new AllocateUnitCommand(lane, orderWt, "u-1", 1));
        Files.writeString(Path.of(unit.worktreePath()).resolve("unit.txt"), "unit-change\n", StandardCharsets.UTF_8);
        UnitMergeResult mergedUnit = adapter.integrateUnitIntoLane(
                new IntegrateUnitCommand(lane, orderWt, unit, "feat: unit 1", "u1"));
        assertTrue(mergedUnit.merged());
        assertTrue(Files.exists(Path.of(orderWt.getWorktreePath()).resolve("unit.txt")));
        assertFalse(Files.exists(orderRepo.resolve("unit.txt")));
        adapter.cleanupSecondaryUnitWorktree(new CleanupUnitCommand(lane, orderWt, unit));
        assertFalse(Files.exists(Path.of(unit.worktreePath())));

        // Sequential local --no-ff merge to base (no push).
        List<LaneMergeToBaseResult> baseMerges = adapter.mergeLaneToBase(lane, "u1");
        assertTrue(baseMerges.stream().allMatch(LaneMergeToBaseResult::merged));
        assertTrue(Files.exists(orderRepo.resolve("unit.txt")));

        adapter.releaseLaneWorktrees(lane, true);
        assertFalse(Files.exists(Path.of(orderWt.getWorktreePath())));
        assertTrue(runner.run(orderRepo, List.of("show-ref", "--verify", "refs/heads/feature/feat-t4")).success());
    }

    @Test
    void rollbackRemovesCreatedWorktreesAndBranchesWhenLaterRepoFails() throws Exception {
        Path goodRepo = initRepo("good-repo", "master");
        Path badRepo = initRepo("bad-repo", "master");
        LaneWorkspace lane = LaneWorkspace.reserve(
                new ReserveSpec("lane-rb", "plan-rb", "u1", "rollback-me", 1, Map.of()), NOW);

        assertThrows(IllegalStateException.class, () -> adapter.provisionLaneWorktrees(
                new ProvisionLaneWorktreesCommand(
                        lane,
                        List.of(
                                new LaneRepoTarget("good", goodRepo.toString(), "master", null, null),
                                new LaneRepoTarget("bad", badRepo.toString(), "nonexistent-branch", null, null)),
                        Map.of())));
        assertFalse(runner.run(goodRepo, List.of("show-ref", "--verify", "refs/heads/feature/rollback-me")).success());
        assertFalse(Files.exists(worktreeRoot.resolve("rollback-me")));
    }

    @Test
    void runnerStrictlyForbidsGitPush() throws Exception {
        Path repo = initRepo("nopush-repo", "master");
        assertThrows(SecurityException.class, () -> runner.run(repo, List.of("push", "origin", "master")));
        assertThrows(SecurityException.class,
                () -> runner.run(repo, List.of("-C", repo.toString(), "push", "origin", "master")));
        assertThrows(SecurityException.class,
                () -> runner.run(repo, List.of("-c", "core.autocrlf=false", "push")));
    }

    private Path initRepo(String name, String branch) throws IOException {
        Path dir = realTemp.resolve(name);
        Files.createDirectories(dir);
        execGit(dir, List.of("init", "-b", branch));
        execGit(dir, List.of("config", "user.name", "Test User"));
        execGit(dir, List.of("config", "user.email", "test@example.com"));
        Files.writeString(dir.resolve("README.md"), "# " + name + "\n", StandardCharsets.UTF_8);
        execGit(dir, List.of("add", "README.md"));
        execGit(dir, List.of("commit", "-m", "init"));
        return dir.toRealPath();
    }

    private void execGit(Path dir, List<String> args) {
        LaneGitCommandRunner.GitResult res = runner.run(dir, args);
        assertTrue(res.success(), () -> "git " + String.join(" ", args) + " failed: " + res.stderr());
    }
}
