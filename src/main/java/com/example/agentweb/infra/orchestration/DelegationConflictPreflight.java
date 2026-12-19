package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.worktree.WorktreeFileGateway;
import com.example.agentweb.infra.orchestration.DelegationGitCommandRunner.GitCommandResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Performs side-effect-free merge conflict preflight checks before integrating a
 * delegation branch into the main working branch.
 *
 * <p>Uses {@code git merge-tree --write-tree} on Git 2.38+ and falls back to a
 * temporary detached worktree trial merge when the flag is unavailable.</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
final class DelegationConflictPreflight {

    private static final int EXIT_CONFLICT = 1;
    private static final int EXIT_USAGE = 129;
    private static final int MAX_SUMMARY_CHARS = 2000;
    private static final String PREFLIGHT_PREFIX = "pf-";
    private static final Pattern CONFLICT_LINE_PATTERN =
            Pattern.compile("CONFLICT \\([^)]+\\): .* in (.+)$");
    private static final Pattern HEX_OID_PATTERN = Pattern.compile("^[0-9a-fA-F]{40,64}$");

    private final DelegationGitCommandRunner runner;
    private final WorktreeFileGateway fileGateway;

    DelegationConflictPreflight(DelegationGitCommandRunner runner, WorktreeFileGateway fileGateway) {
        this.runner = runner;
        this.fileGateway = fileGateway;
    }

    PreflightResult check(Path mainRepoDir, String mainHead, String delHead, Path preflightRoot) {
        List<String> args = List.of(
                "-c", "core.quotePath=false",
                "merge-tree", "--write-tree", "--name-only", "--messages",
                mainHead, delHead);
        GitCommandResult result = runner.run(mainRepoDir, args);
        if (result.isSuccess()) {
            return PreflightResult.noConflict();
        }
        if (isUnsupportedMergeTree(result)) {
            return checkViaDetachedWorktree(mainRepoDir, mainHead, delHead, preflightRoot);
        }
        if (result.exitCode() == EXIT_CONFLICT) {
            return parseMergeTreeOutput(result.stdout(), result.stderr());
        }
        throw new IllegalStateException("Conflict preflight failed: " + truncate(combinedText(result)));
    }

    PreflightResult checkViaDetachedWorktree(Path mainRepoDir,
                                             String mainHead,
                                             String delHead,
                                             Path preflightRoot) {
        Path tempPath = preflightRoot.resolve(PREFLIGHT_PREFIX + UUID.randomUUID());
        boolean worktreeAdded = false;
        try {
            Files.createDirectories(preflightRoot);
            GitCommandResult add = runner.run(
                    mainRepoDir, List.of("worktree", "add", "--detach", tempPath.toString(), mainHead));
            if (!add.isSuccess()) {
                throw new IllegalStateException("Failed to create preflight worktree: "
                        + truncate(combinedText(add)));
            }
            worktreeAdded = true;
            return runTrialMerge(tempPath, delHead);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to prepare preflight directory", ex);
        } finally {
            cleanupTrialWorktree(mainRepoDir, tempPath, worktreeAdded);
        }
    }

    static PreflightResult parseMergeTreeOutput(String stdout, String stderr) {
        String safeOut = stdout == null ? "" : stdout;
        String safeErr = stderr == null ? "" : stderr;
        String[] lines = safeOut.split("\\r?\\n");
        Set<String> files = extractHeaderFiles(lines);
        if (files.isEmpty()) {
            extractFallbackConflictFiles(lines, files);
        }
        String summary = truncate(joinOutput(safeOut, safeErr));
        return new PreflightResult(false, new ArrayList<>(files), summary);
    }

    private PreflightResult runTrialMerge(Path tempPath, String delHead) {
        GitCommandResult merge = runner.run(
                tempPath, List.of("merge", "--no-commit", "--no-ff", delHead));
        if (merge.isSuccess()) {
            return PreflightResult.noConflict();
        }
        GitCommandResult unmerged = runner.run(
                tempPath, List.of("-c", "core.quotePath=false", "diff", "--name-only", "--diff-filter=U"));
        List<String> files = parseNonBlankLines(unmerged.stdout());
        return new PreflightResult(false, files, truncate(combinedText(merge)));
    }

    private void cleanupTrialWorktree(Path mainRepoDir, Path tempPath, boolean worktreeAdded) {
        if (worktreeAdded) {
            runner.run(tempPath, List.of("merge", "--abort"));
            runner.run(mainRepoDir, List.of("worktree", "remove", "--force", tempPath.toString()));
            runner.run(mainRepoDir, List.of("worktree", "prune"));
        }
        try {
            fileGateway.deleteRecursively(tempPath);
        } catch (IOException ignored) {
            // Best-effort temp directory cleanup.
        }
    }

    private static Set<String> extractHeaderFiles(String[] lines) {
        Set<String> files = new LinkedHashSet<>();
        int index = 0;
        if (lines.length > 0 && HEX_OID_PATTERN.matcher(lines[0].trim()).matches()) {
            index = 1;
        }
        while (index < lines.length) {
            String line = lines[index].trim();
            if (line.isEmpty()) {
                break;
            }
            if (!line.startsWith("Auto-merging ") && !line.startsWith("CONFLICT ")) {
                files.add(line);
            }
            index++;
        }
        return files;
    }

    private static void extractFallbackConflictFiles(String[] lines, Set<String> files) {
        for (String line : lines) {
            Matcher matcher = CONFLICT_LINE_PATTERN.matcher(line.trim());
            if (matcher.find()) {
                files.add(matcher.group(1).trim());
            }
        }
    }

    private static List<String> parseNonBlankLines(String text) {
        if (text == null || text.trim().isEmpty()) {
            return Collections.emptyList();
        }
        List<String> lines = new ArrayList<>();
        for (String raw : text.split("\\r?\\n")) {
            String trimmed = raw.trim();
            if (!trimmed.isEmpty()) {
                lines.add(trimmed);
            }
        }
        return lines;
    }

    private static boolean isUnsupportedMergeTree(GitCommandResult result) {
        if (result.exitCode() == EXIT_USAGE) {
            return true;
        }
        String err = combinedText(result).toLowerCase(Locale.ROOT);
        return err.contains("unknown option") || err.contains("usage: git merge-tree");
    }

    private static String combinedText(GitCommandResult result) {
        return joinOutput(result.stdout(), result.stderr());
    }

    private static String joinOutput(String stdout, String stderr) {
        String out = stdout == null ? "" : stdout.trim();
        String err = stderr == null ? "" : stderr.trim();
        if (out.isEmpty()) {
            return err;
        }
        if (err.isEmpty()) {
            return out;
        }
        return out + "\n" + err;
    }

    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        if (text.length() <= MAX_SUMMARY_CHARS) {
            return text;
        }
        return text.substring(0, MAX_SUMMARY_CHARS);
    }

    /**
     * Outcome of a conflict preflight check.
     *
     * @param clean         {@code true} if the merge applies cleanly without conflicts
     * @param conflictFiles conflicting file paths when {@code clean} is {@code false}
     * @param summary       truncated diagnostic summary
     * @author zhourui
     * @since 2026-12-19
     */
    record PreflightResult(boolean clean, List<String> conflictFiles, String summary) {

        PreflightResult {
            conflictFiles = conflictFiles == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(conflictFiles));
            summary = summary == null ? "" : summary;
        }

        static PreflightResult noConflict() {
            return new PreflightResult(true, Collections.emptyList(), "");
        }
    }
}
