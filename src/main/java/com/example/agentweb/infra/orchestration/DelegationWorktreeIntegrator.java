package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.port.IntegrateWorktreeRequest;
import com.example.agentweb.app.orchestration.port.IntegrationOutcome;
import com.example.agentweb.app.orchestration.port.RepoIntegrationResult;
import com.example.agentweb.domain.orchestration.DelegationIntegrationStatus;
import com.example.agentweb.domain.orchestration.DelegationMergeOutcome;
import com.example.agentweb.domain.orchestration.DelegationMergeStrategy;
import com.example.agentweb.domain.orchestration.DelegationRepoWorktree;
import com.example.agentweb.domain.orchestration.DelegationWorktree;
import com.example.agentweb.infra.orchestration.DelegationConflictPreflight.PreflightResult;
import com.example.agentweb.infra.orchestration.DelegationGitCommandRunner.GitCommandResult;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Coordinates per-repository serial locks, conflict preflight checks, and local
 * merge execution (never running {@code git push}) for delegation worktrees.
 *
 * @author zhourui
 * @since 2026-12-19
 */
final class DelegationWorktreeIntegrator {

    private static final String PREFLIGHT_DIR_NAME = ".preflight";
    private static final String DEFAULT_MERGE_MESSAGE =
            "chore(delegation): integrate role agent changes";

    private final DelegationGitCommandRunner runner;
    private final DelegationConflictPreflight preflight;
    private final DelegationWorktreePathSupport pathSupport;
    private final ConcurrentHashMap<Path, ReentrantLock> repoLocks = new ConcurrentHashMap<>();

    DelegationWorktreeIntegrator(DelegationGitCommandRunner runner,
                                DelegationConflictPreflight preflight,
                                DelegationWorktreePathSupport pathSupport) {
        this.runner = runner;
        this.preflight = preflight;
        this.pathSupport = pathSupport;
    }

    IntegrationOutcome integrate(IntegrateWorktreeRequest request) {
        Path workspaceDir = pathSupport.resolveExistingDirectory(request.workingDir());
        List<LockedRepoTarget> targets = buildSortedTargets(workspaceDir, request.worktree());
        List<ReentrantLock> acquired = lockInOrder(targets);
        try {
            return executeLockedIntegration(targets, request);
        } finally {
            unlockInReverse(acquired);
        }
    }

    private IntegrationOutcome executeLockedIntegration(List<LockedRepoTarget> targets,
                                                        IntegrateWorktreeRequest request) {
        Path preflightRoot = pathSupport.ensureWorktreesRoot().resolve(PREFLIGHT_DIR_NAME);
        List<PreflightEntry> inspected = new ArrayList<>(targets.size());
        List<RepoIntegrationResult> preflightResults = new ArrayList<>();
        List<String> conflicts = new ArrayList<>();
        boolean anyConflict = false;
        boolean anyRejected = false;
        for (LockedRepoTarget target : targets) {
            PreflightEntry item = inspectTarget(target, request.strategy(), preflightRoot);
            inspected.add(item);
            if (item.immediateResult() == null) {
                continue;
            }
            RepoIntegrationResult immediate = item.immediateResult();
            preflightResults.add(immediate);
            if (immediate.getOutcome() == DelegationMergeOutcome.CONFLICT) {
                anyConflict = true;
                collectConflicts(conflicts, target.entry().getRepoRelPath(), immediate.getConflictFiles());
            } else if (immediate.getOutcome() == DelegationMergeOutcome.REJECTED) {
                anyRejected = true;
            }
        }
        if (anyConflict || anyRejected) {
            DelegationIntegrationStatus status = anyConflict
                    ? DelegationIntegrationStatus.CONFLICT
                    : DelegationIntegrationStatus.UNMERGED;
            String msg = anyConflict ? "Merge conflicts detected" : "Integration rejected";
            return new IntegrationOutcome(status, preflightResults, conflicts, msg);
        }
        return performSerialMerges(inspected, request);
    }

    private PreflightEntry inspectTarget(LockedRepoTarget target,
                                         DelegationMergeStrategy strategy,
                                         Path preflightRoot) {
        Path mainRepoDir = target.mainRepoDir();
        String mainHead = resolveHeadCommit(mainRepoDir);
        String delHead = resolveDelegationHead(mainRepoDir, target.entry());
        if (isAlreadyIntegrated(mainRepoDir, target.entry().getBaseCommit(), mainHead, delHead)) {
            return immediateEntry(target, mainHead, delHead, buildNoopResult(target, strategy, mainHead));
        }
        if (!isMainRepoClean(mainRepoDir)) {
            return immediateEntry(target, mainHead, delHead, buildRejectedResult(target, strategy, mainHead));
        }
        PreflightResult check = preflight.check(mainRepoDir, mainHead, delHead, preflightRoot);
        if (!check.clean()) {
            return immediateEntry(
                    target, mainHead, delHead, buildConflictResult(target, strategy, mainHead, check));
        }
        return new PreflightEntry(target, mainHead, delHead, true, null);
    }

    private IntegrationOutcome performSerialMerges(List<PreflightEntry> inspected,
                                                   IntegrateWorktreeRequest request) {
        Map<String, String> identityEnv = runner.buildIdentityOnlyEnv(request.userId());
        List<RepoIntegrationResult> results = new ArrayList<>(inspected.size());
        for (PreflightEntry item : inspected) {
            if (!item.needsMerge()) {
                results.add(item.immediateResult());
                continue;
            }
            RepoIntegrationResult merged = mergeSingleRepo(item, request.strategy(), identityEnv);
            results.add(merged);
            if (merged.getOutcome() != DelegationMergeOutcome.INTEGRATED) {
                return new IntegrationOutcome(
                        DelegationIntegrationStatus.UNMERGED,
                        results,
                        Collections.emptyList(),
                        merged.getSummary());
            }
        }
        return new IntegrationOutcome(
                DelegationIntegrationStatus.INTEGRATED,
                results,
                Collections.emptyList(),
                "Integrated cleanly");
    }

    private RepoIntegrationResult mergeSingleRepo(PreflightEntry item,
                                                  DelegationMergeStrategy strategy,
                                                  Map<String, String> identityEnv) {
        Path mainRepoDir = item.target().mainRepoDir();
        String relPath = item.target().entry().getRepoRelPath();
        String msg = DEFAULT_MERGE_MESSAGE + " (" + item.target().entry().getPrivateRef() + ")";
        GitCommandResult mergeResult = strategy == DelegationMergeStrategy.SQUASH_COMMIT
                ? runSquashMerge(mainRepoDir, item.delHead(), msg, identityEnv)
                : runNoFfMerge(mainRepoDir, item.delHead(), msg, identityEnv);
        if (!mergeResult.isSuccess()) {
            rollbackFailedMerge(mainRepoDir, item.mainHead(), strategy);
            return RepoIntegrationResult.builder()
                    .repoRelPath(relPath)
                    .strategy(strategy)
                    .beforeCommit(item.mainHead())
                    .outcome(DelegationMergeOutcome.FAILED)
                    .summary("Merge failed: " + mergeResult.stderr().trim())
                    .build();
        }
        return RepoIntegrationResult.builder()
                .repoRelPath(relPath)
                .strategy(strategy)
                .beforeCommit(item.mainHead())
                .afterCommit(resolveHeadCommit(mainRepoDir))
                .outcome(DelegationMergeOutcome.INTEGRATED)
                .summary("Integrated cleanly")
                .build();
    }

    private GitCommandResult runNoFfMerge(Path repoDir,
                                          String delHead,
                                          String message,
                                          Map<String, String> identityEnv) {
        List<String> cmd = runner.buildCommitCommand(
                repoDir, identityEnv,
                List.of("merge", "--no-ff", "--no-gpg-sign", "-m", message, delHead));
        return runner.run(repoDir, cmd, identityEnv);
    }

    private GitCommandResult runSquashMerge(Path repoDir,
                                            String delHead,
                                            String message,
                                            Map<String, String> identityEnv) {
        GitCommandResult squash = runner.run(
                repoDir, List.of("merge", "--squash", delHead), identityEnv);
        if (!squash.isSuccess()) {
            return squash;
        }
        List<String> commitCmd = runner.buildCommitCommand(
                repoDir, identityEnv,
                List.of("commit", "--no-gpg-sign", "-m", message));
        return runner.run(repoDir, commitCmd, identityEnv);
    }

    private void rollbackFailedMerge(Path repoDir,
                                     String beforeHead,
                                     DelegationMergeStrategy strategy) {
        if (strategy == DelegationMergeStrategy.SQUASH_COMMIT) {
            runner.run(repoDir, List.of("reset", "--hard", beforeHead));
        } else {
            runner.run(repoDir, List.of("merge", "--abort"));
        }
    }

    private boolean isAlreadyIntegrated(Path mainRepoDir,
                                        String baseCommit,
                                        String mainHead,
                                        String delHead) {
        if (delHead.equals(baseCommit)) {
            return true;
        }
        GitCommandResult ancestor = runner.run(
                mainRepoDir, List.of("merge-base", "--is-ancestor", delHead, mainHead));
        return ancestor.isSuccess();
    }

    private boolean isMainRepoClean(Path mainRepoDir) {
        GitCommandResult status = runner.run(mainRepoDir, List.of("status", "--porcelain"));
        if (!status.isSuccess() || !status.stdout().trim().isEmpty()) {
            return false;
        }
        GitCommandResult mergeHead = runner.run(
                mainRepoDir, List.of("rev-parse", "--verify", "--quiet", "MERGE_HEAD"));
        return !mergeHead.isSuccess();
    }

    private String resolveHeadCommit(Path repoDir) {
        GitCommandResult head = runner.run(repoDir, List.of("rev-parse", "--verify", "HEAD"));
        if (!head.isSuccess()) {
            throw new IllegalStateException("Repository has no valid HEAD commit: " + repoDir);
        }
        return head.stdout().trim();
    }

    private String resolveDelegationHead(Path mainRepoDir, DelegationRepoWorktree entry) {
        if (!DelegationWorktreePathSupport.isBlank(entry.getHeadCommit())) {
            return entry.getHeadCommit();
        }
        GitCommandResult rev = runner.run(
                mainRepoDir, List.of("rev-parse", "--verify", "refs/heads/" + entry.getPrivateRef()));
        if (!rev.isSuccess()) {
            throw new IllegalStateException("Delegation ref not found: " + entry.getPrivateRef());
        }
        return rev.stdout().trim();
    }

    private List<LockedRepoTarget> buildSortedTargets(Path workspaceDir, DelegationWorktree worktree) {
        List<LockedRepoTarget> targets = new ArrayList<>(worktree.getRepos().size());
        for (DelegationRepoWorktree entry : worktree.getRepos()) {
            Path mainRepoDir = pathSupport.resolveMainRepoDir(workspaceDir, entry.getRepoRelPath());
            targets.add(new LockedRepoTarget(mainRepoDir, entry));
        }
        targets.sort(Comparator.comparing(t -> t.mainRepoDir().toString()));
        return targets;
    }

    private List<ReentrantLock> lockInOrder(List<LockedRepoTarget> targets) {
        List<ReentrantLock> locks = new ArrayList<>(targets.size());
        for (LockedRepoTarget target : targets) {
            ReentrantLock lock = repoLocks.computeIfAbsent(target.mainRepoDir(), k -> new ReentrantLock());
            lock.lock();
            locks.add(lock);
        }
        return locks;
    }

    private void unlockInReverse(List<ReentrantLock> locks) {
        for (int i = locks.size() - 1; i >= 0; i--) {
            locks.get(i).unlock();
        }
    }

    private static PreflightEntry immediateEntry(LockedRepoTarget target,
                                                 String mainHead,
                                                 String delHead,
                                                 RepoIntegrationResult result) {
        return new PreflightEntry(target, mainHead, delHead, false, result);
    }

    private static RepoIntegrationResult buildNoopResult(LockedRepoTarget target,
                                                         DelegationMergeStrategy strategy,
                                                         String mainHead) {
        return RepoIntegrationResult.builder()
                .repoRelPath(target.entry().getRepoRelPath())
                .strategy(strategy)
                .beforeCommit(mainHead)
                .afterCommit(mainHead)
                .outcome(DelegationMergeOutcome.INTEGRATED)
                .summary("Already integrated or no changes")
                .build();
    }

    private static RepoIntegrationResult buildRejectedResult(LockedRepoTarget target,
                                                             DelegationMergeStrategy strategy,
                                                             String mainHead) {
        return RepoIntegrationResult.builder()
                .repoRelPath(target.entry().getRepoRelPath())
                .strategy(strategy)
                .beforeCommit(mainHead)
                .outcome(DelegationMergeOutcome.REJECTED)
                .summary("Main repository has uncommitted changes or an in-progress merge")
                .build();
    }

    private static RepoIntegrationResult buildConflictResult(LockedRepoTarget target,
                                                             DelegationMergeStrategy strategy,
                                                             String mainHead,
                                                             PreflightResult check) {
        return RepoIntegrationResult.builder()
                .repoRelPath(target.entry().getRepoRelPath())
                .strategy(strategy)
                .beforeCommit(mainHead)
                .outcome(DelegationMergeOutcome.CONFLICT)
                .conflictFiles(check.conflictFiles())
                .summary(check.summary())
                .build();
    }

    private static void collectConflicts(List<String> target, String relPath, List<String> files) {
        for (String file : files) {
            String entry = DelegationWorktreePathSupport.SINGLE_REPO_PATH.equals(relPath)
                    ? file
                    : relPath + "/" + file;
            target.add(entry);
        }
    }

    /**
     * Target repository paired with its canonical directory lock key.
     *
     * @param mainRepoDir canonical main repository path
     * @param entry       delegation repository worktree entry
     * @since 2026-12-19
     */
    private record LockedRepoTarget(Path mainRepoDir, DelegationRepoWorktree entry) {
    }

    /**
     * Per-repository preflight evaluation result prior to serial merge execution.
     *
     * @param target          locked target descriptor
     * @param mainHead        main branch HEAD before integration
     * @param delHead         delegation branch HEAD to integrate
     * @param needsMerge      {@code true} when a merge command should be executed
     * @param immediateResult short-circuit result when no merge is required
     * @since 2026-12-19
     */
    private record PreflightEntry(LockedRepoTarget target,
                                  String mainHead,
                                  String delHead,
                                  boolean needsMerge,
                                  RepoIntegrationResult immediateResult) {
    }
}
