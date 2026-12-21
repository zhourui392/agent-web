package com.example.agentweb.infra.lane;

import com.example.agentweb.app.lane.LaneModels.LaneMergeToBaseResult;
import com.example.agentweb.app.lane.LaneModels.SecondaryUnitWorktree;
import com.example.agentweb.app.lane.LaneModels.UnitMergeResult;
import com.example.agentweb.app.lane.port.LaneEnvRenderer;
import com.example.agentweb.app.lane.port.LaneEnvRenderer.RenderedEnv;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway;
import com.example.agentweb.app.worktree.WorktreeFileGateway;
import com.example.agentweb.domain.lane.LaneRepoWorktree;
import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.infra.git.GitProcessEnvCustomizer;
import com.example.agentweb.infra.lane.LaneGitCommandRunner.GitResult;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Git CLI adapter implementing native multi-repository Lane worktrees, short-lived
 * secondary unit worktrees (merged ONLY back to the Lane integration branch), and
 * sequential local {@code --no-ff} merges to base with NO {@code git push}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class GitLaneWorktreeAdapter implements LaneWorktreeGateway {

    private static final String UNITS_DIR = ".units";
    private static final String UNIT_BRANCH_PREFIX = "wt-unit/";

    private final LaneWorktreeProperties properties;
    private final LaneEnvRenderer envRenderer;
    private final WorktreeFileGateway fileGateway;
    private final LaneGitCommandRunner runner;
    private final Clock clock;
    private final ConcurrentHashMap<Path, ReentrantLock> repoLocks = new ConcurrentHashMap<>();

    /**
     * Constructs the adapter.
     *
     * @param properties              lane worktree root properties
     * @param envRenderer             env template renderer
     * @param fileGateway             filesystem deletion helper
     * @param gitProcessEnvCustomizer Git commit identity customizer (never used for push creds)
     * @param clock                   system clock
     */
    public GitLaneWorktreeAdapter(LaneWorktreeProperties properties,
                                  LaneEnvRenderer envRenderer,
                                  WorktreeFileGateway fileGateway,
                                  GitProcessEnvCustomizer gitProcessEnvCustomizer,
                                  Clock clock) {
        this.properties = properties;
        this.envRenderer = envRenderer;
        this.fileGateway = fileGateway;
        this.runner = new LaneGitCommandRunner(gitProcessEnvCustomizer);
        this.clock = clock;
    }

    @Override
    public List<LaneRepoWorktree> provisionLaneWorktrees(ProvisionLaneWorktreesCommand command) {
        LaneWorkspace lane = command.lane();
        Path root = ensureWorktreeRoot();
        Path laneDir = root.resolve(lane.getLaneSlug());
        List<CreatedRepo> created = new ArrayList<>();
        try {
            Files.createDirectories(laneDir);
            ProvisionContext ctx = new ProvisionContext(
                    lane, laneDir.toRealPath(), lane.branchName(), command.allocatedPorts(), created, clock.instant());
            List<LaneRepoWorktree> result = new ArrayList<>(command.targets().size());
            for (LaneRepoTarget target : command.targets()) {
                result.add(provisionSingleRepo(ctx, target));
            }
            return result;
        } catch (IOException | RuntimeException ex) {
            rollbackCreatedRepos(created, laneDir, root);
            throw ex instanceof RuntimeException re
                    ? re
                    : new IllegalStateException("Failed to provision lane worktrees: " + lane.getLaneId(), ex);
        }
    }

    @Override
    public SecondaryUnitWorktree allocateSecondaryUnitWorktree(AllocateUnitCommand command) {
        LaneWorkspace lane = command.lane();
        LaneRepoWorktree repo = command.repo();
        Path root = ensureWorktreeRoot();
        Path laneWtPath = resolveGuardedPath(repo.getWorktreePath(), root);
        Path mainRepoDir = resolveExistingDir(repo.getRepoPath());
        String unitSlug = LaneWorkspace.normalizeSlug(command.unitId()) + "-" + command.attemptNo();
        String unitBranch = UNIT_BRANCH_PREFIX + lane.getLaneSlug() + "/" + unitSlug;
        Path unitDir = root.resolve(lane.getLaneSlug()).resolve(UNITS_DIR).resolve(repo.getServiceId() + "-" + unitSlug);
        String laneHead = resolveCommit(laneWtPath, "HEAD");
        try {
            Files.createDirectories(unitDir.getParent());
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to prepare secondary unit directory: " + unitDir, ex);
        }
        GitResult add = runner.run(mainRepoDir,
                List.of("worktree", "add", "-b", unitBranch, unitDir.toString(), laneHead));
        if (!add.success()) {
            throw new IllegalStateException("Failed to allocate secondary unit worktree: " + add.stderr().trim());
        }
        Path realUnitDir = resolveExistingDir(unitDir.toString());
        return new SecondaryUnitWorktree(lane.getLaneId(), repo.getServiceId(),
                command.unitId(), command.attemptNo(), unitBranch, laneHead, realUnitDir.toString());
    }

    @Override
    public UnitMergeResult integrateUnitIntoLane(IntegrateUnitCommand command) {
        LaneRepoWorktree repo = command.repo();
        SecondaryUnitWorktree unit = command.unitWorktree();
        Path root = ensureWorktreeRoot();
        Path laneWtPath = resolveGuardedPath(repo.getWorktreePath(), root);
        Path unitWtPath = resolveGuardedPath(unit.worktreePath(), root);
        ReentrantLock lock = repoLocks.computeIfAbsent(laneWtPath, ignored -> new ReentrantLock());
        lock.lock();
        try {
            return executeUnitMergeIntoLane(laneWtPath, unitWtPath, unit, command);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void cleanupSecondaryUnitWorktree(CleanupUnitCommand command) {
        Path root = ensureWorktreeRoot();
        Path unitsBase = root.resolve(command.lane().getLaneSlug()).resolve(UNITS_DIR);
        Path unitPath = resolveGuardedPath(command.unitWorktree().worktreePath(), unitsBase);
        Path mainRepoDir = resolveExistingDir(command.repo().getRepoPath());
        if (Files.exists(unitPath, LinkOption.NOFOLLOW_LINKS)) {
            runner.run(mainRepoDir, List.of("worktree", "remove", "--force", unitPath.toString()));
            deleteQuietly(unitPath, unitsBase);
        }
        runner.run(mainRepoDir, List.of("worktree", "prune"));
        String branch = command.unitWorktree().branchName();
        if (branch.startsWith(UNIT_BRANCH_PREFIX)) {
            runner.run(mainRepoDir, List.of("branch", "-D", branch));
        }
    }

    @Override
    public List<LaneMergeToBaseResult> mergeLaneToBase(LaneWorkspace lane, String actorUserId) {
        List<LaneRepoWorktree> sorted = new ArrayList<>(lane.getRepos());
        sorted.sort(Comparator.comparing(r -> resolveExistingDir(r.getRepoPath()).toString()));
        List<ReentrantLock> locks = lockMainRepos(sorted);
        try {
            Map<String, String> env = runner.buildIdentityOnlyEnv(actorUserId);
            List<LaneMergeToBaseResult> results = new ArrayList<>(sorted.size());
            for (LaneRepoWorktree repo : sorted) {
                LaneMergeToBaseResult res = mergeSingleLaneRepoToBase(lane, repo, env);
                results.add(res);
                if (!res.merged()) {
                    break;
                }
            }
            return results;
        } finally {
            for (int i = locks.size() - 1; i >= 0; i--) {
                locks.get(i).unlock();
            }
        }
    }

    @Override
    public List<String> releaseLaneWorktrees(LaneWorkspace lane, boolean force) {
        Path root = ensureWorktreeRoot();
        Path laneDir = root.resolve(lane.getLaneSlug());
        List<String> warnings = new ArrayList<>();
        for (LaneRepoWorktree repo : lane.getRepos()) {
            releaseSingleWorktree(repo, root, force, warnings);
        }
        if (Files.exists(laneDir, LinkOption.NOFOLLOW_LINKS)) {
            deleteQuietly(laneDir, root);
        }
        return warnings;
    }

    private LaneRepoWorktree provisionSingleRepo(ProvisionContext ctx, LaneRepoTarget target) throws IOException {
        Path mainRepoDir = resolveExistingDir(target.repoPath());
        String baseCommit = resolveCommit(mainRepoDir, target.baseBranch());
        Path targetWt = ctx.realLaneDir().resolve(target.serviceId());
        if (!targetWt.normalize().startsWith(ctx.realLaneDir())) {
            throw new IllegalArgumentException("Service worktree escapes lane dir: " + target.serviceId());
        }
        GitResult add = runner.run(mainRepoDir,
                List.of("worktree", "add", "-b", ctx.branchName(), targetWt.toString(), baseCommit));
        if (!add.success()) {
            throw new IllegalStateException("git worktree add failed for "
                    + target.serviceId() + ": " + add.stderr().trim());
        }
        Path realWt = targetWt.toRealPath();
        ctx.created().add(new CreatedRepo(mainRepoDir, realWt, ctx.branchName()));
        EnvWriteOutcome envOutcome = writeEnvIfConfigured(ctx.lane(), target, realWt, ctx.allPorts());
        return LaneRepoWorktree.builder()
                .id("lwt-" + UUID.randomUUID())
                .laneId(ctx.lane().getLaneId())
                .serviceId(target.serviceId())
                .repoPath(mainRepoDir.toString())
                .baseRef(target.baseBranch())
                .baseCommit(baseCommit)
                .branchName(ctx.branchName())
                .worktreePath(realWt.toString())
                .allocatedPort(target.allocatedPort())
                .envFileWritten(envOutcome.writtenPath())
                .envKeys(envOutcome.keys())
                .createdAt(ctx.now())
                .build();
    }

    private EnvWriteOutcome writeEnvIfConfigured(LaneWorkspace lane,
                                                 LaneRepoTarget target,
                                                 Path realWt,
                                                 Map<String, Integer> allPorts) {
        LaneServiceProfile profile = target.profile();
        if (profile == null || profile.getEnvFile() == null || profile.getEnvTemplates().isEmpty()) {
            return new EnvWriteOutcome(null, List.of());
        }
        RenderedEnv rendered = envRenderer.render(
                profile.getEnvTemplates(), lane.getVibeTag(), target.allocatedPort(), allPorts);
        if (rendered.values().isEmpty()) {
            return new EnvWriteOutcome(null, List.of());
        }
        Path envPath = realWt.resolve(profile.getEnvFile());
        List<String> keys = envRenderer.mergeWriteEnvFile(realWt, envPath, rendered.values());
        return new EnvWriteOutcome(envPath.toString(), keys);
    }

    private UnitMergeResult executeUnitMergeIntoLane(Path laneWtPath,
                                                     Path unitWtPath,
                                                     SecondaryUnitWorktree unit,
                                                     IntegrateUnitCommand command) {
        Map<String, String> env = runner.buildIdentityOnlyEnv(command.actorUserId());
        String beforeHead = resolveCommit(laneWtPath, "HEAD");
        snapshotUnitIfDirty(unitWtPath, command.commitMessage(), env);
        String unitHead = resolveCommit(unitWtPath, "HEAD");
        if (isAncestor(laneWtPath, unitHead, beforeHead)) {
            return new UnitMergeResult(true, false, beforeHead, beforeHead, List.of(), "Already integrated");
        }
        if (!isRepoClean(laneWtPath)) {
            return new UnitMergeResult(false, false, beforeHead, null, List.of(),
                    "Lane integration worktree has uncommitted changes");
        }
        String msg = (command.commitMessage() == null || command.commitMessage().isBlank())
                ? "chore(lane): integrate unit " + unit.unitId()
                : command.commitMessage().trim();
        List<String> cmd = runner.withCommitIdentityIfMissing(laneWtPath, env,
                List.of("merge", "--no-ff", "--no-gpg-sign", "-m", msg, unit.branchName()));
        GitResult merge = runner.run(laneWtPath, cmd, env);
        if (!merge.success()) {
            List<String> conflicts = listConflictFiles(laneWtPath);
            runner.run(laneWtPath, List.of("merge", "--abort"));
            return new UnitMergeResult(false, !conflicts.isEmpty(), beforeHead, null,
                    conflicts, "Unit merge failed: " + merge.stderr().trim());
        }
        return new UnitMergeResult(true, false, beforeHead,
                resolveCommit(laneWtPath, "HEAD"), List.of(), "Merged into lane branch");
    }

    private void snapshotUnitIfDirty(Path unitWtPath, String message, Map<String, String> env) {
        if (isRepoClean(unitWtPath)) {
            return;
        }
        runner.run(unitWtPath, List.of("add", "-A"), env);
        GitResult cached = runner.run(unitWtPath, List.of("diff", "--cached", "--quiet"));
        if (cached.success()) {
            return;
        }
        String commitMsg = (message == null || message.isBlank()) ? "chore(unit): snapshot changes" : message.trim();
        List<String> cmd = runner.withCommitIdentityIfMissing(unitWtPath, env,
                List.of("commit", "--no-gpg-sign", "-m", commitMsg));
        GitResult commit = runner.run(unitWtPath, cmd, env);
        if (!commit.success()) {
            throw new IllegalStateException("Unit snapshot commit failed: " + commit.stderr().trim());
        }
    }

    private LaneMergeToBaseResult mergeSingleLaneRepoToBase(LaneWorkspace lane,
                                                            LaneRepoWorktree repo,
                                                            Map<String, String> env) {
        Path mainRepoDir = resolveExistingDir(repo.getRepoPath());
        String mainHead = resolveCommit(mainRepoDir, "HEAD");
        String laneHead = resolveCommit(mainRepoDir, "refs/heads/" + repo.getBranchName());
        if (isAncestor(mainRepoDir, laneHead, mainHead)) {
            return new LaneMergeToBaseResult(repo.getServiceId(), mainRepoDir.toString(),
                    repo.getBaseRef(), true, false, false, mainHead, mainHead, List.of(), "Already merged");
        }
        if (!isRepoClean(mainRepoDir)) {
            return new LaneMergeToBaseResult(repo.getServiceId(), mainRepoDir.toString(),
                    repo.getBaseRef(), false, false, true, mainHead, null, List.of(),
                    "Main repository has uncommitted changes or an in-progress merge");
        }
        String msg = "merge(lane): " + lane.getVibeTag() + " into " + repo.getBaseRef();
        List<String> cmd = runner.withCommitIdentityIfMissing(mainRepoDir, env,
                List.of("merge", "--no-ff", "--no-gpg-sign", "-m", msg, repo.getBranchName()));
        GitResult merge = runner.run(mainRepoDir, cmd, env);
        if (!merge.success()) {
            List<String> conflicts = listConflictFiles(mainRepoDir);
            runner.run(mainRepoDir, List.of("merge", "--abort"));
            return new LaneMergeToBaseResult(repo.getServiceId(), mainRepoDir.toString(),
                    repo.getBaseRef(), false, !conflicts.isEmpty(), false, mainHead, null,
                    conflicts, "Merge conflict or failure: " + merge.stderr().trim());
        }
        return new LaneMergeToBaseResult(repo.getServiceId(), mainRepoDir.toString(),
                repo.getBaseRef(), true, false, false, mainHead,
                resolveCommit(mainRepoDir, "HEAD"), List.of(), "Merged cleanly (local, no push)");
    }

    private void releaseSingleWorktree(LaneRepoWorktree repo, Path root, boolean force, List<String> warnings) {
        Path mainRepoDir = resolveExistingDir(repo.getRepoPath());
        Path wtPath = resolveGuardedPath(repo.getWorktreePath(), root);
        if (Files.exists(wtPath, LinkOption.NOFOLLOW_LINKS)) {
            if (!force && !isRepoClean(wtPath)) {
                throw new IllegalStateException("Worktree has uncommitted changes: " + repo.getServiceId());
            }
            List<String> args = force
                    ? List.of("worktree", "remove", "--force", wtPath.toString())
                    : List.of("worktree", "remove", wtPath.toString());
            GitResult removed = runner.run(mainRepoDir, args);
            if (!removed.success()) {
                warnings.add("git worktree remove warning for " + repo.getServiceId() + ": " + removed.stderr().trim());
            }
            deleteQuietly(wtPath, root);
        }
        runner.run(mainRepoDir, List.of("worktree", "prune"));
    }

    private void rollbackCreatedRepos(List<CreatedRepo> created, Path laneDir, Path root) {
        for (int i = created.size() - 1; i >= 0; i--) {
            CreatedRepo item = created.get(i);
            runner.run(item.mainRepoDir(), List.of("worktree", "remove", "--force", item.worktreePath().toString()));
            runner.run(item.mainRepoDir(), List.of("worktree", "prune"));
            runner.run(item.mainRepoDir(), List.of("branch", "-D", item.branchName()));
        }
        deleteQuietly(laneDir, root);
    }

    private List<ReentrantLock> lockMainRepos(List<LaneRepoWorktree> sorted) {
        List<ReentrantLock> acquired = new ArrayList<>(sorted.size());
        for (LaneRepoWorktree repo : sorted) {
            Path canonical = resolveExistingDir(repo.getRepoPath());
            ReentrantLock lock = repoLocks.computeIfAbsent(canonical, ignored -> new ReentrantLock());
            lock.lock();
            acquired.add(lock);
        }
        return acquired;
    }

    private Path ensureWorktreeRoot() {
        Path raw = Paths.get(properties.getWorktreeRoot()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(raw);
            return raw.toRealPath();
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot prepare lane worktree root: " + raw, ex);
        }
    }

    private Path resolveExistingDir(String rawPath) {
        try {
            Path real = Paths.get(rawPath).toRealPath();
            if (!Files.isDirectory(real)) {
                throw new IllegalArgumentException("Not a directory: " + rawPath);
            }
            return real;
        } catch (IOException ex) {
            throw new IllegalStateException("Directory missing: " + rawPath, ex);
        }
    }

    private Path resolveGuardedPath(String rawPath, Path baseRoot) {
        Path normalized = Paths.get(rawPath).toAbsolutePath().normalize();
        Path resolved = Files.exists(normalized, LinkOption.NOFOLLOW_LINKS)
                ? resolveReal(normalized)
                : normalized;
        if (!resolved.startsWith(baseRoot) || resolved.equals(baseRoot)) {
            throw new IllegalStateException("Path escapes lane worktree root: " + rawPath);
        }
        return resolved;
    }

    private Path resolveReal(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException ex) {
            return path;
        }
    }

    private void deleteQuietly(Path target, Path baseRoot) {
        if (!target.normalize().startsWith(baseRoot) || target.normalize().equals(baseRoot)) {
            return;
        }
        try {
            fileGateway.deleteRecursively(target);
        } catch (IOException ignored) {
            // Best-effort cleanup.
        }
    }

    private String resolveCommit(Path repoDir, String ref) {
        GitResult res = runner.run(repoDir, List.of("rev-parse", "--verify", ref + "^{commit}"));
        if (!res.success()) {
            throw new IllegalStateException("Cannot resolve ref " + ref + " in " + repoDir);
        }
        return res.stdout().trim();
    }

    private boolean isAncestor(Path repoDir, String ancestor, String descendant) {
        return runner.run(repoDir, List.of("merge-base", "--is-ancestor", ancestor, descendant)).success();
    }

    private boolean isRepoClean(Path repoDir) {
        GitResult status = runner.run(repoDir, List.of("status", "--porcelain"));
        if (!status.success() || !status.stdout().trim().isEmpty()) {
            return false;
        }
        return !runner.run(repoDir, List.of("rev-parse", "--verify", "--quiet", "MERGE_HEAD")).success();
    }

    private List<String> listConflictFiles(Path repoDir) {
        GitResult res = runner.run(repoDir, List.of("diff", "--name-only", "--diff-filter=U"));
        if (!res.success() || res.stdout().isBlank()) {
            return List.of();
        }
        return res.stdout().lines().map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /**
     * Context shared while provisioning repositories for a single lane.
     *
     * @param lane        owning lane workspace
     * @param realLaneDir real lane directory root
     * @param branchName  integration branch name
     * @param allPorts    allocated port map
     * @param created     rollback list
     * @param now         creation timestamp
     * @author zhourui
     * @since 2026-12-20
     */
    private record ProvisionContext(LaneWorkspace lane, Path realLaneDir, String branchName,
                                    Map<String, Integer> allPorts, List<CreatedRepo> created, Instant now) {
    }

    /**
     * Tracks a created repo worktree for failure rollback.
     *
     * @param mainRepoDir  main repository path
     * @param worktreePath created worktree directory
     * @param branchName   created branch name
     * @author zhourui
     * @since 2026-12-20
     */
    private record CreatedRepo(Path mainRepoDir, Path worktreePath, String branchName) {
    }

    /**
     * Outcome of writing an env file for one provisioned repo.
     *
     * @param writtenPath absolute written env file path
     * @param keys        written key names
     * @author zhourui
     * @since 2026-12-20
     */
    private record EnvWriteOutcome(String writtenPath, List<String> keys) {
    }
}
