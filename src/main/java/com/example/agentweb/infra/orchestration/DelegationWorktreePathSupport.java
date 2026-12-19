package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.worktree.GitRepoEntry;
import com.example.agentweb.app.worktree.WorktreeFileGateway;
import com.example.agentweb.config.runtime.CommonRuntimeProperties;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared path normalization, repository discovery, boundary checks, and text
 * formatting helpers for delegation worktree management.
 *
 * @author zhourui
 * @since 2026-12-19
 */
final class DelegationWorktreePathSupport {

    static final String WORKTREES_DIR_NAME = "delegation-worktrees";
    static final String SINGLE_REPO_PATH = ".";
    private static final String GIT_DIR_NAME = ".git";

    private final CommonRuntimeProperties runtimeProperties;
    private final WorktreeFileGateway worktreeFileGateway;

    DelegationWorktreePathSupport(CommonRuntimeProperties runtimeProperties,
                                  WorktreeFileGateway worktreeFileGateway) {
        this.runtimeProperties = runtimeProperties;
        this.worktreeFileGateway = worktreeFileGateway;
    }

    Path ensureWorktreesRoot() {
        Path raw = Paths.get(runtimeProperties.getTempRoot())
                .toAbsolutePath()
                .normalize()
                .resolve(WORKTREES_DIR_NAME);
        try {
            Files.createDirectories(raw);
            return raw.toRealPath();
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot prepare delegation worktrees root: " + raw, ex);
        }
    }

    List<DiscoveredRepo> selectRepos(Path workspaceDir, List<String> targetRepos) {
        Map<String, DiscoveredRepo> discovered = discoverRepos(workspaceDir);
        if (discovered.isEmpty()) {
            throw new IllegalStateException("No Git repositories found in workspace: " + workspaceDir);
        }
        if (targetRepos == null || targetRepos.isEmpty()) {
            return new ArrayList<>(discovered.values());
        }
        List<DiscoveredRepo> selected = new ArrayList<>(targetRepos.size());
        for (String raw : targetRepos) {
            String normalized = normalizeRepoRelPath(raw);
            DiscoveredRepo match = discovered.get(normalized);
            if (match == null) {
                throw new IllegalArgumentException("Unknown target repository: " + raw);
            }
            if (!selected.contains(match)) {
                selected.add(match);
            }
        }
        return selected;
    }

    Map<String, DiscoveredRepo> discoverRepos(Path workspaceDir) {
        Map<String, DiscoveredRepo> map = new LinkedHashMap<>();
        if (Files.exists(workspaceDir.resolve(GIT_DIR_NAME))) {
            map.put(SINGLE_REPO_PATH, new DiscoveredRepo(SINGLE_REPO_PATH, workspaceDir));
            return map;
        }
        try {
            List<GitRepoEntry> entries = worktreeFileGateway.collectGitRepos(workspaceDir);
            for (GitRepoEntry entry : entries) {
                String rel = entry.relativePath().toString().replace('\\', '/');
                Path realRepo = entry.dir().toPath().toRealPath();
                map.put(rel, new DiscoveredRepo(rel, realRepo));
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to discover repositories in " + workspaceDir, ex);
        }
        return map;
    }

    Path resolveExistingDirectory(String rawPath) {
        if (isBlank(rawPath)) {
            throw new IllegalArgumentException("Directory path must not be blank");
        }
        try {
            Path real = Paths.get(rawPath.trim()).toRealPath();
            if (!Files.isDirectory(real)) {
                throw new IllegalArgumentException("Path is not a directory: " + rawPath);
            }
            return real;
        } catch (IOException ex) {
            throw new IllegalArgumentException("Directory does not exist: " + rawPath, ex);
        }
    }

    Path resolveMainRepoDir(Path workspaceDir, String repoRelPath) {
        String normalized = normalizeRepoRelPath(repoRelPath);
        Path candidate = SINGLE_REPO_PATH.equals(normalized)
                ? workspaceDir
                : workspaceDir.resolve(normalized);
        try {
            Path real = candidate.toRealPath();
            if (!real.startsWith(workspaceDir)) {
                throw new IllegalStateException("Repository escapes workspace root: " + repoRelPath);
            }
            return real;
        } catch (IOException ex) {
            throw new IllegalStateException("Main repository directory missing: " + repoRelPath, ex);
        }
    }

    Path resolveGuardedPath(String rawPath, Path baseRoot) {
        Path normalized = Paths.get(rawPath.trim()).toAbsolutePath().normalize();
        Path resolved = Files.exists(normalized)
                ? resolveRealQuietly(normalized)
                : resolveViaAncestor(normalized);
        if (!resolved.startsWith(baseRoot) || resolved.equals(baseRoot)) {
            throw new IllegalStateException("Worktree path outside delegation root: " + rawPath);
        }
        return resolved;
    }

    void deleteDirectoryIfInside(Path target, Path baseRoot, List<String> errors) {
        if (!target.startsWith(baseRoot) || target.equals(baseRoot)) {
            throw new IllegalStateException("Refusing to delete path outside delegation root: " + target);
        }
        try {
            worktreeFileGateway.deleteRecursively(target);
        } catch (IOException ex) {
            errors.add("Failed to delete directory " + target);
        }
    }

    void deleteQuietly(Path target) {
        try {
            worktreeFileGateway.deleteRecursively(target);
        } catch (IOException ignored) {
            // Best-effort rollback cleanup.
        }
    }

    void pruneEmptyParent(Path parent, Path baseRoot) {
        if (parent == null || !parent.startsWith(baseRoot) || parent.equals(baseRoot)) {
            return;
        }
        try {
            if (Files.isDirectory(parent) && Files.list(parent).findAny().isEmpty()) {
                Files.deleteIfExists(parent);
            }
        } catch (IOException ignored) {
            // Best-effort cleanup of empty run bucket.
        }
    }

    static String normalizeRepoRelPath(String raw) {
        if (isBlank(raw)) {
            throw new IllegalArgumentException("repoRelPath must not be blank");
        }
        String value = raw.trim().replace('\\', '/');
        if (SINGLE_REPO_PATH.equals(value)) {
            return SINGLE_REPO_PATH;
        }
        if (value.startsWith("/")) {
            throw new IllegalArgumentException("repoRelPath must be relative: " + raw);
        }
        for (String segment : value.split("/")) {
            if (segment.isEmpty() || SINGLE_REPO_PATH.equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException("Invalid repoRelPath: " + raw);
            }
        }
        return value;
    }

    static String validateRelativeFilePath(String raw) {
        String value = raw.trim();
        if (value.indexOf('\0') >= 0 || value.startsWith("/") || value.startsWith("-")
                || value.contains("\\")) {
            throw new IllegalArgumentException("Invalid filePath: " + raw);
        }
        for (String segment : value.split("/")) {
            if ("..".equals(segment)) {
                throw new IllegalArgumentException("filePath must not traverse directories: " + raw);
            }
        }
        return value;
    }

    static List<String> parseNonBlankLines(String text) {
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

    static String truncate(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxChars);
    }

    static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private Path resolveRealQuietly(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException ex) {
            return path;
        }
    }

    private Path resolveViaAncestor(Path candidate) {
        Path ancestor = candidate;
        while (ancestor != null && !Files.exists(ancestor)) {
            ancestor = ancestor.getParent();
        }
        if (ancestor == null) {
            return candidate;
        }
        Path realAncestor = resolveRealQuietly(ancestor);
        return realAncestor.resolve(ancestor.relativize(candidate)).normalize();
    }

    /**
     * Discovered Git repository within a workspace.
     *
     * @param relPath POSIX relative path ({@code "."} for a single-repo workspace)
     * @param repoDir normalized real repository directory path
     * @since 2026-12-19
     */
    record DiscoveredRepo(String relPath, Path repoDir) {
    }
}
