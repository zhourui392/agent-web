package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.git.GitEnvResolver;
import com.example.agentweb.app.git.GitEnvSpec;
import com.example.agentweb.app.orchestration.port.AllocateWorktreeRequest;
import com.example.agentweb.app.orchestration.port.CleanupOutcome;
import com.example.agentweb.app.orchestration.port.CleanupWorktreeRequest;
import com.example.agentweb.app.orchestration.port.DelegationDiffDetail;
import com.example.agentweb.app.orchestration.port.DiffDetailRequest;
import com.example.agentweb.app.orchestration.port.IntegrateWorktreeRequest;
import com.example.agentweb.app.orchestration.port.IntegrationOutcome;
import com.example.agentweb.app.orchestration.port.RepoIntegrationResult;
import com.example.agentweb.app.orchestration.port.SnapshotWorktreeRequest;
import com.example.agentweb.config.runtime.CommonRuntimeProperties;
import com.example.agentweb.domain.orchestration.DelegationCleanupStatus;
import com.example.agentweb.domain.orchestration.DelegationIntegrationStatus;
import com.example.agentweb.domain.orchestration.DelegationMergeOutcome;
import com.example.agentweb.domain.orchestration.DelegationMergeStrategy;
import com.example.agentweb.domain.orchestration.DelegationRepoWorktree;
import com.example.agentweb.domain.orchestration.DelegationWorktree;
import com.example.agentweb.domain.orchestration.DirtyWorkspaceException;
import com.example.agentweb.domain.worktree.UserSlug;
import com.example.agentweb.infra.git.GitAskpassScript;
import com.example.agentweb.infra.git.GitProcessEnvCustomizer;
import com.example.agentweb.infra.git.LocalWorktreeFileGateway;
import com.example.agentweb.infra.orchestration.DelegationConflictPreflight.PreflightResult;
import com.example.agentweb.infra.orchestration.DelegationGitCommandRunner.GitCommandResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Real Git integration tests covering U2 acceptance scenarios T5 through T9.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Tag("git-integration")
class GitDelegationWorktreeAdapterIntegrationTest {

    private static final String USER_ID = "alice@example.com";
    private static final String OTHER_USER_ID = "bob@example.com";
    private static final int SMALL_DIFF_LIMIT = 40;

    @TempDir
    Path tempDir;

    private Path realTempDir;
    private Path runtimeTempRoot;
    private GitAskpassScript askpassScript;
    private DelegationGitCommandRunner gitRunner;
    private LocalWorktreeFileGateway fileGateway;
    private GitDelegationWorktreeAdapter adapter;

    @BeforeEach
    void setUp() throws IOException {
        realTempDir = tempDir.toRealPath();
        runtimeTempRoot = realTempDir.resolve("runtime-temp");
        GitEnvResolver envResolver = mock(GitEnvResolver.class);
        Map<String, String> identity = Map.of(
                "GIT_AUTHOR_NAME", "Alice",
                "GIT_AUTHOR_EMAIL", "alice@example.com",
                "GIT_COMMITTER_NAME", "Alice",
                "GIT_COMMITTER_EMAIL", "alice@example.com");
        GitEnvSpec spec = new GitEnvSpec(identity, "alice", "secret-token");
        when(envResolver.resolve(USER_ID)).thenReturn(spec);
        when(envResolver.resolve(OTHER_USER_ID)).thenReturn(GitEnvSpec.EMPTY);
        askpassScript = mock(GitAskpassScript.class);
        GitProcessEnvCustomizer customizer = new GitProcessEnvCustomizer(envResolver, askpassScript);
        CommonRuntimeProperties props = new CommonRuntimeProperties();
        props.setTempRoot(runtimeTempRoot.toString());
        fileGateway = new LocalWorktreeFileGateway();
        gitRunner = new DelegationGitCommandRunner(customizer);
        adapter = new GitDelegationWorktreeAdapter(props, fileGateway, customizer);
    }

    @Test
    void t5DualConcurrentWritersIsolateAndAutoSnapshotWithoutPushCreds() throws Exception {
        RepoWithRemote fixture = initRepoWithBareOrigin("t5-repo");
        DelegationWorktree wtA = allocateSingle(fixture.repoDir(), "run-t5", "del-a", false);
        DelegationWorktree wtB = allocateSingle(fixture.repoDir(), "run-t5", "del-b", false);
        Path dirA = Path.of(wtA.primaryWorktreePath());
        Path dirB = Path.of(wtB.primaryWorktreePath());

        CompletableFuture<Void> writeA = CompletableFuture.runAsync(() -> {
            writeText(dirA.resolve("a.txt"), "line1\nline2\nline3\n");
            execGit(dirA, List.of("add", "a.txt"));
            execGit(dirA, List.of("commit", "-m", "manual commit A"));
        });
        CompletableFuture<Void> writeB = CompletableFuture.runAsync(
                () -> writeText(dirB.resolve("b.txt"), "beta-1\nbeta-2\nbeta-3\nbeta-4\n"));
        CompletableFuture.allOf(writeA, writeB).join();

        DelegationWorktree snapA = adapter.snapshot(new SnapshotWorktreeRequest(USER_ID, wtA, "snap A"));
        DelegationWorktree snapB = adapter.snapshot(new SnapshotWorktreeRequest(USER_ID, wtB, "snap B"));

        assertNotEquals(wtA.getRepos().get(0).getPrivateRef(), wtB.getRepos().get(0).getPrivateRef());
        assertTrue(snapA.hasAnyChanges());
        assertTrue(snapB.hasAnyChanges());
        assertEquals(1, snapB.totalChangedFiles());
        assertTrue(snapB.totalInsertions() > 0);
        assertTrue(snapB.getRepos().get(0).getDiffStat().contains("b.txt"));
        String author = execGit(dirB, List.of("log", "-1", "--format=%an <%ae>")).stdout().trim();
        assertEquals("Alice <alice@example.com>", author);
        assertTrue(execGit(dirB, List.of("status", "--porcelain")).stdout().trim().isEmpty());
        assertFalse(Files.exists(fixture.repoDir().resolve("a.txt")));
        assertFalse(Files.exists(fixture.repoDir().resolve("b.txt")));
        assertEquals(fixture.initialCommit(), readRemoteHead(fixture.originDir()));
        verify(askpassScript, never()).ensureScript();

        DelegationDiffDetail filtered = adapter.diffDetail(
                new DiffDetailRequest(snapB, ".", "b.txt", SMALL_DIFF_LIMIT));
        assertEquals(List.of("b.txt"), filtered.changedFiles());
        assertTrue(filtered.truncated());
    }

    @Test
    void t6SerialIntegrationAndConcurrentLockLeaveMainCleanWithoutPushing() throws Exception {
        RepoWithRemote fixture = initRepoWithBareOrigin("t6-repo");
        DelegationWorktree wtA = allocateSingle(fixture.repoDir(), "run-t6", "del-a", false);
        DelegationWorktree wtB = allocateSingle(fixture.repoDir(), "run-t6", "del-b", false);
        writeText(Path.of(wtA.primaryWorktreePath()).resolve("feature-a.txt"), "from A\n");
        writeText(Path.of(wtB.primaryWorktreePath()).resolve("feature-b.txt"), "from B\n");
        DelegationWorktree snapA = adapter.snapshot(new SnapshotWorktreeRequest(USER_ID, wtA, "add A"));
        DelegationWorktree snapB = adapter.snapshot(new SnapshotWorktreeRequest(USER_ID, wtB, "add B"));

        IntegrationOutcome outA = adapter.integrate(new IntegrateWorktreeRequest(
                USER_ID, fixture.repoDir().toString(), snapA, DelegationMergeStrategy.MERGE_NO_FF));
        IntegrationOutcome outB = adapter.integrate(new IntegrateWorktreeRequest(
                USER_ID, fixture.repoDir().toString(), snapB, DelegationMergeStrategy.SQUASH_COMMIT));

        assertEquals(DelegationIntegrationStatus.INTEGRATED, outA.integrationStatus());
        assertEquals(DelegationIntegrationStatus.INTEGRATED, outB.integrationStatus());
        RepoIntegrationResult resA = outA.repoResults().get(0);
        RepoIntegrationResult resB = outB.repoResults().get(0);
        assertEquals(DelegationMergeOutcome.INTEGRATED, resA.getOutcome());
        assertEquals(resA.getAfterCommit(), resB.getBeforeCommit());
        assertTrue(Files.exists(fixture.repoDir().resolve("feature-a.txt")));
        assertTrue(Files.exists(fixture.repoDir().resolve("feature-b.txt")));
        assertTrue(execGit(fixture.repoDir(), List.of("status", "--porcelain")).stdout().trim().isEmpty());
        assertEquals(fixture.initialCommit(), readRemoteHead(fixture.originDir()));

        IntegrationOutcome idempotent = adapter.integrate(new IntegrateWorktreeRequest(
                USER_ID, fixture.repoDir().toString(), snapA, DelegationMergeStrategy.MERGE_NO_FF));
        assertEquals(DelegationIntegrationStatus.INTEGRATED, idempotent.integrationStatus());
        assertEquals(resB.getAfterCommit(), idempotent.repoResults().get(0).getAfterCommit());

        verifyConcurrentIntegrateSerializesCleanly();
    }

    private void verifyConcurrentIntegrateSerializesCleanly() throws IOException {
        RepoWithRemote lockRepo = initRepoWithBareOrigin("t6-lock-repo");
        DelegationWorktree wt1 = allocateSingle(lockRepo.repoDir(), "run-lock", "del-1", false);
        DelegationWorktree wt2 = allocateSingle(lockRepo.repoDir(), "run-lock", "del-2", false);
        writeText(Path.of(wt1.primaryWorktreePath()).resolve("one.txt"), "one\n");
        writeText(Path.of(wt2.primaryWorktreePath()).resolve("two.txt"), "two\n");
        DelegationWorktree snap1 = adapter.snapshot(new SnapshotWorktreeRequest(USER_ID, wt1, "one"));
        DelegationWorktree snap2 = adapter.snapshot(new SnapshotWorktreeRequest(USER_ID, wt2, "two"));

        CompletableFuture<IntegrationOutcome> f1 = CompletableFuture.supplyAsync(() -> adapter.integrate(
                new IntegrateWorktreeRequest(
                        USER_ID, lockRepo.repoDir().toString(), snap1, DelegationMergeStrategy.MERGE_NO_FF)));
        CompletableFuture<IntegrationOutcome> f2 = CompletableFuture.supplyAsync(() -> adapter.integrate(
                new IntegrateWorktreeRequest(
                        USER_ID, lockRepo.repoDir().toString(), snap2, DelegationMergeStrategy.MERGE_NO_FF)));
        CompletableFuture.allOf(f1, f2).join();

        assertEquals(DelegationIntegrationStatus.INTEGRATED, f1.join().integrationStatus());
        assertEquals(DelegationIntegrationStatus.INTEGRATED, f2.join().integrationStatus());
        assertTrue(Files.exists(lockRepo.repoDir().resolve("one.txt")));
        assertTrue(Files.exists(lockRepo.repoDir().resolve("two.txt")));
        assertEquals(lockRepo.initialCommit(), readRemoteHead(lockRepo.originDir()));
    }

    @Test
    void t7ConflictPreflightAbortsCleanlyAndDetachedFallbackMatches() throws Exception {
        RepoWithRemote fixture = initRepoWithBareOrigin("t7-repo");
        DelegationWorktree wtA = allocateSingle(fixture.repoDir(), "run-t7", "del-a", false);
        DelegationWorktree wtB = allocateSingle(fixture.repoDir(), "run-t7", "del-b", false);
        writeText(Path.of(wtA.primaryWorktreePath()).resolve("shared.txt"), "winner-A\n");
        writeText(Path.of(wtB.primaryWorktreePath()).resolve("shared.txt"), "conflicting-B\n");
        DelegationWorktree snapA = adapter.snapshot(new SnapshotWorktreeRequest(USER_ID, wtA, "edit A"));
        DelegationWorktree snapB = adapter.snapshot(new SnapshotWorktreeRequest(USER_ID, wtB, "edit B"));

        IntegrationOutcome outA = adapter.integrate(new IntegrateWorktreeRequest(
                USER_ID, fixture.repoDir().toString(), snapA, DelegationMergeStrategy.MERGE_NO_FF));
        assertEquals(DelegationIntegrationStatus.INTEGRATED, outA.integrationStatus());
        String headAfterA = outA.repoResults().get(0).getAfterCommit();

        IntegrationOutcome outB = adapter.integrate(new IntegrateWorktreeRequest(
                USER_ID, fixture.repoDir().toString(), snapB, DelegationMergeStrategy.MERGE_NO_FF));
        assertEquals(DelegationIntegrationStatus.CONFLICT, outB.integrationStatus());
        assertTrue(outB.conflictFiles().contains("shared.txt"));
        assertNull(outB.repoResults().get(0).getAfterCommit());
        assertEquals("winner-A\n", Files.readString(fixture.repoDir().resolve("shared.txt")));
        assertTrue(execGit(fixture.repoDir(), List.of("status", "--porcelain")).stdout().trim().isEmpty());
        assertFalse(Files.exists(fixture.repoDir().resolve(".git/MERGE_HEAD")));

        DelegationConflictPreflight preflight = new DelegationConflictPreflight(gitRunner, fileGateway);
        PreflightResult fallback = preflight.checkViaDetachedWorktree(
                fixture.repoDir(),
                headAfterA,
                snapB.getRepos().get(0).getHeadCommit(),
                runtimeTempRoot.resolve("preflight-test"));
        assertFalse(fallback.clean());
        assertTrue(fallback.conflictFiles().contains("shared.txt"));

        writeText(fixture.repoDir().resolve("shared.txt"), "dirty-main\n");
        IntegrationOutcome rejected = adapter.integrate(new IntegrateWorktreeRequest(
                USER_ID, fixture.repoDir().toString(), snapB, DelegationMergeStrategy.MERGE_NO_FF));
        assertEquals(DelegationIntegrationStatus.UNMERGED, rejected.integrationStatus());
        assertEquals(DelegationMergeOutcome.REJECTED, rejected.repoResults().get(0).getOutcome());
        assertEquals("dirty-main\n", Files.readString(fixture.repoDir().resolve("shared.txt")));
    }

    @Test
    void t8DirtyWorkspaceFailsByDefaultAndStashCreatePreservesMainAndStashList() throws Exception {
        RepoWithRemote fixture = initRepoWithBareOrigin("t8-repo");
        writeText(fixture.repoDir().resolve("shared.txt"), "dirty-tracked-change\n");

        assertThrows(DirtyWorkspaceException.class,
                () -> allocateSingle(fixture.repoDir(), "run-t8", "del-fail", false));
        assertTrue(execGit(fixture.repoDir(), List.of("worktree", "list", "--porcelain"))
                .stdout().lines().filter(l -> l.startsWith("worktree ")).count() == 1);

        DelegationWorktree wt = allocateSingle(fixture.repoDir(), "run-t8", "del-ok", true);
        DelegationRepoWorktree repoEntry = wt.getRepos().get(0);
        assertTrue(repoEntry.isDirtyBaselineApplied());
        assertEquals("dirty-tracked-change\n",
                Files.readString(Path.of(wt.primaryWorktreePath()).resolve("shared.txt")));
        assertEquals("dirty-tracked-change\n",
                Files.readString(fixture.repoDir().resolve("shared.txt")));
        assertTrue(execGit(fixture.repoDir(), List.of("stash", "list")).stdout().trim().isEmpty());
    }

    @Test
    void t9MultiRepoSelectiveAllocationAndSafeCleanupPreserveOtherBranches() throws Exception {
        Path workspace = realTempDir.resolve("multi-ws");
        Files.createDirectories(workspace.resolve("services"));
        Path repoA = initPlainRepo(workspace.resolve("repo-a"));
        initPlainRepo(workspace.resolve("services/repo-b"));
        String manualWtRef = "wt/" + UserSlug.slug(USER_ID) + "/keep-wt";
        execGit(repoA, List.of("branch", "feature/keep-me"));
        execGit(repoA, List.of("branch", manualWtRef));

        assertThrows(IllegalArgumentException.class, () -> adapter.allocate(
                AllocateWorktreeRequest.builder()
                        .userId(USER_ID)
                        .workingDir(workspace.toString())
                        .runId("run-t9")
                        .delegationId("del-bad")
                        .targetRepos(List.of("../escape"))
                        .build()));

        DelegationWorktree wt = adapter.allocate(AllocateWorktreeRequest.builder()
                .userId(USER_ID)
                .workingDir(workspace.toString())
                .runId("run-t9")
                .delegationId("del-ok")
                .targetRepos(List.of("repo-a"))
                .build());
        assertEquals(1, wt.getRepos().size());
        assertEquals("repo-a", wt.getRepos().get(0).getRepoRelPath());
        String privateRef = wt.getRepos().get(0).getPrivateRef();

        assertThrows(IllegalStateException.class, () -> adapter.cleanup(
                new CleanupWorktreeRequest(OTHER_USER_ID, workspace.toString(), wt)));
        assertTrue(branchExists(repoA, privateRef));

        CleanupOutcome cleaned = adapter.cleanup(
                new CleanupWorktreeRequest(USER_ID, workspace.toString(), wt));
        assertEquals(DelegationCleanupStatus.CLEANED, cleaned.cleanupStatus());
        assertEquals(List.of(privateRef), cleaned.removedRefs());
        assertFalse(Files.exists(Path.of(wt.getWorktreeRoot())));
        assertFalse(branchExists(repoA, privateRef));
        assertTrue(branchExists(repoA, "feature/keep-me"));
        assertTrue(branchExists(repoA, manualWtRef));
        verify(askpassScript, never()).ensureScript();
    }

    private DelegationWorktree allocateSingle(Path repoDir,
                                              String runId,
                                              String delegationId,
                                              boolean includeDirtyBaseline) {
        return adapter.allocate(AllocateWorktreeRequest.builder()
                .userId(USER_ID)
                .workingDir(repoDir.toString())
                .runId(runId)
                .delegationId(delegationId)
                .includeDirtyBaseline(includeDirtyBaseline)
                .build());
    }

    private RepoWithRemote initRepoWithBareOrigin(String name) throws IOException {
        Path originDir = realTempDir.resolve(name + "-origin.git");
        Path repoDir = realTempDir.resolve(name);
        Files.createDirectories(originDir);
        execGit(originDir, List.of("init", "--bare"));
        initPlainRepo(repoDir);
        execGit(repoDir, List.of("remote", "add", "origin", originDir.toString()));
        execGit(repoDir, List.of("push", "-u", "origin", "HEAD:main"));
        String head = execGit(repoDir, List.of("rev-parse", "HEAD")).stdout().trim();
        return new RepoWithRemote(repoDir.toRealPath(), originDir.toRealPath(), head);
    }

    private Path initPlainRepo(Path repoDir) throws IOException {
        Files.createDirectories(repoDir);
        execGit(repoDir, List.of("init"));
        execGit(repoDir, List.of("config", "user.name", "Test User"));
        execGit(repoDir, List.of("config", "user.email", "test@example.com"));
        writeText(repoDir.resolve("shared.txt"), "base-line\n");
        execGit(repoDir, List.of("add", "shared.txt"));
        execGit(repoDir, List.of("commit", "-m", "initial commit"));
        return repoDir.toRealPath();
    }

    private boolean branchExists(Path repoDir, String branch) {
        return gitRunner.run(repoDir, List.of("show-ref", "--verify", "--quiet", "refs/heads/" + branch))
                .isSuccess();
    }

    private String readRemoteHead(Path originDir) {
        return execGit(originDir, List.of("rev-parse", "refs/heads/main")).stdout().trim();
    }

    private GitCommandResult execGit(Path dir, List<String> args) {
        GitCommandResult result = gitRunner.run(dir, args);
        assertTrue(result.isSuccess(), () -> "git " + String.join(" ", args)
                + " failed: " + result.stderr() + " / " + result.stdout());
        return result;
    }

    private static void writeText(Path path, String content) {
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, content, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write test file: " + path, ex);
        }
    }

    /**
     * Test fixture pairing a working repository with its bare origin remote.
     *
     * @param repoDir       main working repository path
     * @param originDir     bare remote repository path
     * @param initialCommit initial pushed commit OID
     * @since 2026-12-19
     */
    private record RepoWithRemote(Path repoDir, Path originDir, String initialCommit) {
    }
}
