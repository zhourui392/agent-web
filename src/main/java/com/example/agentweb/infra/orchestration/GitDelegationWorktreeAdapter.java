package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.port.AllocateWorktreeRequest;
import com.example.agentweb.app.orchestration.port.CleanupOutcome;
import com.example.agentweb.app.orchestration.port.CleanupWorktreeRequest;
import com.example.agentweb.app.orchestration.port.DelegationDiffDetail;
import com.example.agentweb.app.orchestration.port.DelegationWorktreePort;
import com.example.agentweb.app.orchestration.port.DiffDetailRequest;
import com.example.agentweb.app.orchestration.port.IntegrateWorktreeRequest;
import com.example.agentweb.app.orchestration.port.IntegrationOutcome;
import com.example.agentweb.app.orchestration.port.SnapshotWorktreeRequest;
import com.example.agentweb.app.worktree.WorktreeFileGateway;
import com.example.agentweb.config.runtime.CommonRuntimeProperties;
import com.example.agentweb.domain.orchestration.DelegationCleanupStatus;
import com.example.agentweb.domain.orchestration.DelegationIntegrationStatus;
import com.example.agentweb.domain.orchestration.DelegationRepoWorktree;
import com.example.agentweb.domain.orchestration.DelegationWorktree;
import com.example.agentweb.domain.orchestration.DelegationWorktreeNamespace;
import com.example.agentweb.domain.orchestration.DirtyWorkspaceException;
import com.example.agentweb.infra.git.GitProcessEnvCustomizer;
import com.example.agentweb.infra.orchestration.DelegationGitCommandRunner.GitCommandResult;
import com.example.agentweb.infra.orchestration.DelegationWorktreePathSupport.DiscoveredRepo;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Git CLI implementation of {@link DelegationWorktreePort}.
 *
 * <p>Manages single- and multi-repository isolated worktrees under
 * {@code <runtime.temp-root>/delegation-worktrees/}, enforces dirty-baseline checks,
 * auto-snapshots using commit identity only (never push credentials), serializes
 * local merges per canonical repository path with conflict preflight, and removes
 * only verified {@code wt-del/<userSlug>/} refs on cleanup.</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
public class GitDelegationWorktreeAdapter implements DelegationWorktreePort {

    private static final String DEFAULT_SNAPSHOT_MESSAGE =
            "chore(delegation): auto-snapshot role agent changes";
    private static final int MAX_DIFF_STAT_CHARS = 4096;
    private static final int MAX_STATUS_SUMMARY_CHARS = 1024;
    private static final int DEFAULT_DIFF_MAX_BYTES = 32768;
    private static final int MAX_DIFF_BYTES_LIMIT = 262144;
    private static final int NUMSTAT_FIELD_COUNT = 3;

    private final DelegationGitCommandRunner runner;
    private final DelegationWorktreePathSupport pathSupport;
    private final DelegationWorktreeIntegrator integrator;

    /**
     * Constructs the Git delegation worktree adapter.
     *
     * @param runtimeProperties       runtime configuration supplying {@code tempRoot}
     * @param worktreeFileGateway     repository discovery and filesystem gateway
     * @param gitProcessEnvCustomizer user commit identity customizer
     */
    public GitDelegationWorktreeAdapter(CommonRuntimeProperties runtimeProperties,
                                        WorktreeFileGateway worktreeFileGateway,
                                        GitProcessEnvCustomizer gitProcessEnvCustomizer) {
        this.runner = new DelegationGitCommandRunner(gitProcessEnvCustomizer);
        this.pathSupport = new DelegationWorktreePathSupport(runtimeProperties, worktreeFileGateway);
        DelegationConflictPreflight preflight =
                new DelegationConflictPreflight(this.runner, worktreeFileGateway);
        this.integrator = new DelegationWorktreeIntegrator(this.runner, preflight, this.pathSupport);
    }

    @Override
    public DelegationWorktree allocate(AllocateWorktreeRequest request) {
        Path workspaceDir = pathSupport.resolveExistingDirectory(request.getWorkingDir());
        List<DiscoveredRepo> selected = pathSupport.selectRepos(workspaceDir, request.getTargetRepos());
        List<RepoBaseline> baselines = inspectBaselines(selected, request.isIncludeDirtyBaseline());
        Path baseRoot = pathSupport.ensureWorktreesRoot();
        String runShort = DelegationWorktreeNamespace.shortSegment(request.getRunId(), "runId");
        String delShort = DelegationWorktreeNamespace.shortSegment(request.getDelegationId(), "delegationId");
        Path delRoot = baseRoot.resolve(runShort).resolve(delShort);
        String privateRef = DelegationWorktreeNamespace.buildPrivateRef(
                request.getUserId(), request.getRunId(), request.getDelegationId());
        return createAllocatedWorktrees(delRoot, baselines, privateRef);
    }

    @Override
    public DelegationWorktree snapshot(SnapshotWorktreeRequest request) {
        String message = DelegationWorktreePathSupport.isBlank(request.commitMessage())
                ? DEFAULT_SNAPSHOT_MESSAGE
                : request.commitMessage().trim();
        Map<String, String> identityEnv = runner.buildIdentityOnlyEnv(request.userId());
        List<DelegationRepoWorktree> updated = new ArrayList<>(request.worktree().getRepos().size());
        for (DelegationRepoWorktree entry : request.worktree().getRepos()) {
            updated.add(snapshotSingleRepo(entry, message, identityEnv));
        }
        return request.worktree().withRepos(updated);
    }

    @Override
    public DelegationDiffDetail diffDetail(DiffDetailRequest request) {
        DelegationRepoWorktree repo = resolveTargetRepo(request.worktree(), request.repoRelPath());
        Path worktreeDir = pathSupport.resolveExistingDirectory(repo.getWorktreePath());
        String range = repo.getBaseCommit() + ".." + repo.getHeadCommit();
        GitCommandResult names = runner.run(
                worktreeDir, List.of("-c", "core.quotePath=false", "diff", "--name-only", range));
        List<String> changedFiles = DelegationWorktreePathSupport.parseNonBlankLines(names.stdout());
        GitCommandResult diff = runner.run(
                worktreeDir, buildDiffArgs(range, request.filePath()), normalizeMaxBytes(request.maxBytes()));
        if (!diff.isSuccess()) {
            throw new IllegalStateException("Failed to inspect diff: " + diff.stderr().trim());
        }
        return new DelegationDiffDetail(
                repo.getRepoRelPath(), diff.stdout(), diff.stdoutTruncated(), changedFiles);
    }

    @Override
    public IntegrationOutcome integrate(IntegrateWorktreeRequest request) {
        return integrator.integrate(request);
    }

    @Override
    public CleanupOutcome cleanup(CleanupWorktreeRequest request) {
        request.worktree().validateAllRemovable(request.userId());
        Path workspaceDir = pathSupport.resolveExistingDirectory(request.workingDir());
        Path baseRoot = pathSupport.ensureWorktreesRoot();
        Path worktreeRoot = pathSupport.resolveGuardedPath(request.worktree().getWorktreeRoot(), baseRoot);
        CleanupContext ctx = new CleanupContext(workspaceDir, baseRoot, request.userId());
        for (DelegationRepoWorktree entry : request.worktree().getRepos()) {
            cleanupSingleRepo(ctx, entry);
        }
        pathSupport.deleteDirectoryIfInside(worktreeRoot, baseRoot, ctx.errors);
        pathSupport.pruneEmptyParent(worktreeRoot.getParent(), baseRoot);
        if (!ctx.errors.isEmpty()) {
            return new CleanupOutcome(
                    DelegationCleanupStatus.CLEANUP_FAILED, ctx.removedRefs, String.join("; ", ctx.errors));
        }
        return new CleanupOutcome(DelegationCleanupStatus.CLEANED, ctx.removedRefs, "Cleaned");
    }

    private List<RepoBaseline> inspectBaselines(List<DiscoveredRepo> repos,
                                                boolean includeDirtyBaseline) {
        List<RepoBaseline> baselines = new ArrayList<>(repos.size());
        List<String> dirtyRepos = new ArrayList<>();
        StringBuilder details = new StringBuilder();
        for (DiscoveredRepo repo : repos) {
            String headCommit = resolveHeadCommit(repo.repoDir());
            GitCommandResult status = runner.run(repo.repoDir(), List.of("status", "--porcelain"));
            if (!status.isSuccess()) {
                throw new IllegalStateException("Failed to read git status for " + repo.relPath());
            }
            boolean dirty = !status.stdout().trim().isEmpty();
            if (dirty && !includeDirtyBaseline) {
                dirtyRepos.add(repo.relPath());
                appendStatusSummary(details, repo.relPath(), status.stdout());
            } else {
                baselines.add(resolveRepoBaseline(repo, headCommit, dirty));
            }
        }
        if (!dirtyRepos.isEmpty()) {
            throw new DirtyWorkspaceException(
                    "Main workspace has uncommitted changes in: " + String.join(", ", dirtyRepos),
                    dirtyRepos,
                    DelegationWorktreePathSupport.truncate(details.toString(), MAX_STATUS_SUMMARY_CHARS));
        }
        return baselines;
    }

    private RepoBaseline resolveRepoBaseline(DiscoveredRepo repo, String headCommit, boolean dirty) {
        if (!dirty) {
            return new RepoBaseline(repo, headCommit, false);
        }
        GitCommandResult stash = runner.run(repo.repoDir(), List.of("stash", "create"));
        if (!stash.isSuccess()) {
            throw new IllegalStateException("Failed to snapshot dirty baseline for " + repo.relPath());
        }
        String stashOid = stash.stdout().trim();
        return stashOid.isEmpty()
                ? new RepoBaseline(repo, headCommit, false)
                : new RepoBaseline(repo, stashOid, true);
    }

    private DelegationWorktree createAllocatedWorktrees(Path delRoot,
                                                        List<RepoBaseline> baselines,
                                                        String privateRef) {
        List<CreatedEntry> created = new ArrayList<>(baselines.size());
        try {
            boolean singleRoot = baselines.size() == 1
                    && DelegationWorktreePathSupport.SINGLE_REPO_PATH.equals(baselines.get(0).repo().relPath());
            Path realRoot = singleRoot
                    ? createSingleRepoWorktree(delRoot, baselines.get(0), privateRef, created)
                    : createMultiRepoWorktrees(delRoot, baselines, privateRef, created);
            List<DelegationRepoWorktree> entries = created.stream().map(CreatedEntry::entry).toList();
            return DelegationWorktree.builder()
                    .worktreeRoot(realRoot.toString())
                    .repos(entries)
                    .integrationStatus(DelegationIntegrationStatus.UNMERGED)
                    .cleanupStatus(DelegationCleanupStatus.ACTIVE)
                    .build();
        } catch (RuntimeException | IOException ex) {
            rollbackCreated(created, delRoot, privateRef);
            throw ex instanceof RuntimeException re
                    ? re
                    : new IllegalStateException("Failed to allocate delegation worktree", ex);
        }
    }

    private Path createSingleRepoWorktree(Path delRoot,
                                          RepoBaseline baseline,
                                          String privateRef,
                                          List<CreatedEntry> created) throws IOException {
        Files.createDirectories(delRoot.getParent());
        return addWorktree(baseline, delRoot, privateRef, created);
    }

    private Path createMultiRepoWorktrees(Path delRoot,
                                          List<RepoBaseline> baselines,
                                          String privateRef,
                                          List<CreatedEntry> created) throws IOException {
        Files.createDirectories(delRoot);
        Path realRoot = delRoot.toRealPath();
        for (RepoBaseline baseline : baselines) {
            Path wtPath = realRoot.resolve(baseline.repo().relPath());
            Files.createDirectories(wtPath.getParent());
            addWorktree(baseline, wtPath, privateRef, created);
        }
        return realRoot;
    }

    private Path addWorktree(RepoBaseline baseline,
                             Path targetPath,
                             String privateRef,
                             List<CreatedEntry> created) throws IOException {
        GitCommandResult add = runner.run(
                baseline.repo().repoDir(),
                List.of("worktree", "add", "-b", privateRef, targetPath.toString(), baseline.baseCommit()));
        if (!add.isSuccess()) {
            throw new IllegalStateException("git worktree add failed for "
                    + baseline.repo().relPath() + ": " + add.stderr().trim());
        }
        Path realPath = targetPath.toRealPath();
        DelegationRepoWorktree entry = DelegationRepoWorktree.builder()
                .repoRelPath(baseline.repo().relPath())
                .baseCommit(baseline.baseCommit())
                .worktreePath(realPath.toString())
                .privateRef(privateRef)
                .headCommit(baseline.baseCommit())
                .dirtyBaselineApplied(baseline.dirtyBaselineApplied())
                .build();
        created.add(new CreatedEntry(baseline.repo().repoDir(), realPath, entry));
        return realPath;
    }

    private void rollbackCreated(List<CreatedEntry> created, Path delRoot, String privateRef) {
        for (CreatedEntry item : created) {
            runner.run(item.mainRepoDir(),
                    List.of("worktree", "remove", "--force", item.worktreePath().toString()));
            runner.run(item.mainRepoDir(), List.of("worktree", "prune"));
            runner.run(item.mainRepoDir(), List.of("branch", "-D", privateRef));
        }
        pathSupport.deleteQuietly(delRoot);
    }

    private DelegationRepoWorktree snapshotSingleRepo(DelegationRepoWorktree entry,
                                                      String commitMessage,
                                                      Map<String, String> identityEnv) {
        Path worktreeDir = pathSupport.resolveExistingDirectory(entry.getWorktreePath());
        GitCommandResult status = runner.run(worktreeDir, List.of("status", "--porcelain"));
        if (status.isSuccess() && !status.stdout().trim().isEmpty()) {
            commitWorktreeChanges(worktreeDir, commitMessage, identityEnv);
        }
        String headCommit = resolveHeadCommit(worktreeDir);
        if (entry.getBaseCommit().equals(headCommit)) {
            return entry.toBuilder()
                    .headCommit(headCommit)
                    .changedFilesCount(0)
                    .insertions(0)
                    .deletions(0)
                    .diffStat("")
                    .hasChanges(false)
                    .build();
        }
        DiffMetrics metrics = computeDiffMetrics(worktreeDir, entry.getBaseCommit(), headCommit);
        return entry.toBuilder()
                .headCommit(headCommit)
                .changedFilesCount(metrics.files())
                .insertions(metrics.insertions())
                .deletions(metrics.deletions())
                .diffStat(metrics.diffStat())
                .hasChanges(true)
                .build();
    }

    private void commitWorktreeChanges(Path worktreeDir,
                                       String commitMessage,
                                       Map<String, String> identityEnv) {
        GitCommandResult add = runner.run(worktreeDir, List.of("add", "-A"), identityEnv);
        if (!add.isSuccess()) {
            throw new IllegalStateException("git add -A failed: " + add.stderr().trim());
        }
        GitCommandResult cached = runner.run(worktreeDir, List.of("diff", "--cached", "--quiet"));
        if (cached.isSuccess()) {
            return;
        }
        List<String> commitCmd = runner.buildCommitCommand(
                worktreeDir, identityEnv, List.of("commit", "--no-gpg-sign", "-m", commitMessage));
        GitCommandResult commit = runner.run(worktreeDir, commitCmd, identityEnv);
        if (!commit.isSuccess()) {
            throw new IllegalStateException("Auto-snapshot commit failed: " + commit.stderr().trim());
        }
    }

    private DiffMetrics computeDiffMetrics(Path worktreeDir, String baseCommit, String headCommit) {
        String range = baseCommit + ".." + headCommit;
        GitCommandResult numstat = runner.run(
                worktreeDir, List.of("-c", "core.quotePath=false", "diff", "--numstat", range));
        int files = 0;
        int insertions = 0;
        int deletions = 0;
        for (String line : DelegationWorktreePathSupport.parseNonBlankLines(numstat.stdout())) {
            String[] parts = line.split("\\t", NUMSTAT_FIELD_COUNT);
            if (parts.length == NUMSTAT_FIELD_COUNT) {
                files++;
                insertions += parseNumstatCount(parts[0]);
                deletions += parseNumstatCount(parts[1]);
            }
        }
        GitCommandResult stat = runner.run(worktreeDir, List.of("diff", "--stat", range));
        String diffStat = DelegationWorktreePathSupport.truncate(stat.stdout().trim(), MAX_DIFF_STAT_CHARS);
        return new DiffMetrics(files, insertions, deletions, diffStat);
    }

    private void cleanupSingleRepo(CleanupContext ctx, DelegationRepoWorktree entry) {
        String safeRef = entry.requireRemovablePrivateRef(ctx.userId);
        Path mainRepoDir = pathSupport.resolveMainRepoDir(ctx.workspaceDir, entry.getRepoRelPath());
        Path wtPath = pathSupport.resolveGuardedPath(entry.getWorktreePath(), ctx.baseRoot);
        if (Files.exists(wtPath)) {
            verifyCheckedOutRefIfPresent(wtPath, ctx.userId);
            runner.run(mainRepoDir, List.of("worktree", "remove", "--force", wtPath.toString()));
            pathSupport.deleteDirectoryIfInside(wtPath, ctx.baseRoot, ctx.errors);
        }
        runner.run(mainRepoDir, List.of("worktree", "prune"));
        GitCommandResult refExists = runner.run(
                mainRepoDir, List.of("show-ref", "--verify", "--quiet", "refs/heads/" + safeRef));
        if (refExists.isSuccess()) {
            GitCommandResult deleted = runner.run(mainRepoDir, List.of("branch", "-D", safeRef));
            if (deleted.isSuccess()) {
                ctx.removedRefs.add(safeRef);
            } else {
                ctx.errors.add("Failed to delete branch " + safeRef);
            }
        }
    }

    private void verifyCheckedOutRefIfPresent(Path worktreeDir, String userId) {
        GitCommandResult branch = runner.run(worktreeDir, List.of("rev-parse", "--abbrev-ref", "HEAD"));
        if (!branch.isSuccess()) {
            return;
        }
        String current = branch.stdout().trim();
        if (!current.isEmpty() && !"HEAD".equals(current)) {
            DelegationWorktreeNamespace.requireRemovableRef(current, userId);
        }
    }

    private String resolveHeadCommit(Path repoDir) {
        GitCommandResult head = runner.run(repoDir, List.of("rev-parse", "--verify", "HEAD"));
        if (!head.isSuccess()) {
            throw new IllegalStateException("Repository has no valid HEAD commit: " + repoDir);
        }
        return head.stdout().trim();
    }

    private DelegationRepoWorktree resolveTargetRepo(DelegationWorktree worktree, String repoRelPath) {
        if (DelegationWorktreePathSupport.isBlank(repoRelPath) && worktree.getRepos().size() == 1) {
            return worktree.getRepos().get(0);
        }
        String normalized = DelegationWorktreePathSupport.normalizeRepoRelPath(repoRelPath);
        return worktree.findRepo(normalized)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Unknown repository in worktree: " + repoRelPath));
    }

    private List<String> buildDiffArgs(String range, String filePath) {
        if (DelegationWorktreePathSupport.isBlank(filePath)) {
            return List.of("-c", "core.quotePath=false", "diff", range);
        }
        String safeFile = DelegationWorktreePathSupport.validateRelativeFilePath(filePath);
        return List.of("-c", "core.quotePath=false", "diff", range, "--", safeFile);
    }

    private static int normalizeMaxBytes(int requested) {
        if (requested <= 0) {
            return DEFAULT_DIFF_MAX_BYTES;
        }
        return Math.min(requested, MAX_DIFF_BYTES_LIMIT);
    }

    private static int parseNumstatCount(String token) {
        return "-".equals(token) ? 0 : Integer.parseInt(token);
    }

    private static void appendStatusSummary(StringBuilder target, String relPath, String statusOutput) {
        if (!target.isEmpty()) {
            target.append('\n');
        }
        target.append('[').append(relPath).append("] ").append(statusOutput.trim());
    }

    /**
     * Resolved baseline commit for a single repository prior to worktree creation.
     *
     * @param repo                 discovered repository descriptor
     * @param baseCommit           baseline commit OID
     * @param dirtyBaselineApplied {@code true} if {@code git stash create} produced the baseline
     * @since 2026-12-19
     */
    private record RepoBaseline(DiscoveredRepo repo, String baseCommit, boolean dirtyBaselineApplied) {
    }

    /**
     * Tracks a created worktree entry for rollback if a later repository allocation fails.
     *
     * @param mainRepoDir  canonical main repository directory
     * @param worktreePath real worktree directory path
     * @param entry        domain metadata entry
     * @since 2026-12-19
     */
    private record CreatedEntry(Path mainRepoDir, Path worktreePath, DelegationRepoWorktree entry) {
    }

    /**
     * Summary counts parsed from {@code git diff --numstat} and {@code git diff --stat}.
     *
     * @param files      changed file count
     * @param insertions inserted line count
     * @param deletions  deleted line count
     * @param diffStat   truncated diff stat text
     * @since 2026-12-19
     */
    private record DiffMetrics(int files, int insertions, int deletions, String diffStat) {
    }

    /**
     * Mutable accumulator shared across per-repository cleanup steps.
     *
     * @since 2026-12-19
     */
    private static final class CleanupContext {

        private final Path workspaceDir;
        private final Path baseRoot;
        private final String userId;
        private final List<String> removedRefs = new ArrayList<>();
        private final List<String> errors = new ArrayList<>();

        private CleanupContext(Path workspaceDir, Path baseRoot, String userId) {
            this.workspaceDir = workspaceDir;
            this.baseRoot = baseRoot;
            this.userId = userId;
        }
    }
}
