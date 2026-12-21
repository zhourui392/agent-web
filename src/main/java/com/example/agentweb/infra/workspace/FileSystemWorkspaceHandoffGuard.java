package com.example.agentweb.infra.workspace;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * 在主仓库 {@code .git/info/exclude}（非 Git 目录回退到 {@code .gitignore}）中追加
 * 聊天模式交接文件与隔离工作树条目，best-effort 不阻断创建且不污染仓库工作区状态。
 *
 * @author alex
 * @since 2026-08-06
 */
@Component
public class FileSystemWorkspaceHandoffGuard {

    private static final Logger log = LoggerFactory.getLogger(
            FileSystemWorkspaceHandoffGuard.class);

    private static final String HANDOFF_IGNORE_ENTRY = ".workbench/handoff/";
    private static final String WORKTREE_IGNORE_ENTRY = ".worktrees/";
    private static final String GITIGNORE_FILE = ".gitignore";
    private static final String DOT_GIT = ".git";
    private static final String GITDIR_PREFIX = "gitdir:";
    private static final String APPEND_HEADER =
            "\n# agent-web artifacts\n";

    public void ensureHandoffIgnored(Path workingDir) {
        if (workingDir == null) {
            return;
        }
        try {
            Path target = resolveIgnoreFile(workingDir);
            ensureEntries(target);
        } catch (IOException failure) {
            log.warn("handoff-gitignore-failed repoRoot={} reason={}",
                    workingDir, failure.getMessage());
        }
    }

    private Path resolveIgnoreFile(Path workingDir) throws IOException {
        Path dotGit = workingDir.resolve(DOT_GIT);
        if (Files.isDirectory(dotGit)) {
            return dotGit.resolve("info").resolve("exclude");
        }
        if (Files.isRegularFile(dotGit)) {
            Path commonGitDir = resolveLinkedGitDir(workingDir, dotGit);
            if (commonGitDir != null) {
                return commonGitDir.resolve("info").resolve("exclude");
            }
        }
        return workingDir.resolve(GITIGNORE_FILE);
    }

    private Path resolveLinkedGitDir(Path workingDir, Path dotGitFile) throws IOException {
        for (String line : Files.readAllLines(dotGitFile, StandardCharsets.UTF_8)) {
            String trimmed = line.trim();
            if (!trimmed.startsWith(GITDIR_PREFIX)) {
                continue;
            }
            String rawPath = trimmed.substring(GITDIR_PREFIX.length()).trim();
            if (rawPath.isEmpty()) {
                return null;
            }
            Path gitDir = workingDir.resolve(rawPath).normalize();
            Path commonDirFile = gitDir.resolve("commondir");
            if (Files.isRegularFile(commonDirFile)) {
                String commonRel = Files.readString(commonDirFile, StandardCharsets.UTF_8).trim();
                if (!commonRel.isEmpty()) {
                    return gitDir.resolve(commonRel).normalize();
                }
            }
            return gitDir;
        }
        return null;
    }

    private void ensureEntries(Path ignoreFile) throws IOException {
        String content = readExisting(ignoreFile);
        StringBuilder additions = new StringBuilder();
        if (!content.contains(HANDOFF_IGNORE_ENTRY)) {
            additions.append(HANDOFF_IGNORE_ENTRY).append('\n');
        }
        if (!content.contains(WORKTREE_IGNORE_ENTRY)) {
            additions.append(WORKTREE_IGNORE_ENTRY).append('\n');
        }
        if (additions.length() == 0) {
            return;
        }
        if (ignoreFile.getParent() != null) {
            Files.createDirectories(ignoreFile.getParent());
        }
        String prefix = content.isEmpty() ? APPEND_HEADER.stripLeading() : APPEND_HEADER;
        String appended = content + prefix + additions;
        Files.writeString(ignoreFile, appended, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING);
    }

    private String readExisting(Path ignoreFile) throws IOException {
        if (!Files.isRegularFile(ignoreFile)) {
            return "";
        }
        return Files.readString(ignoreFile, StandardCharsets.UTF_8);
    }
}
