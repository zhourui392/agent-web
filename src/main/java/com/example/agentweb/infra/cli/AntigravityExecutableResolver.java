package com.example.agentweb.infra.cli;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 解析未显式配置路径时的官方 Antigravity CLI ({@code agy}) 可执行文件位置。
 *
 * <p>仅在命令首个参数为裸 {@code agy} 且 {@code PATH} 中未找到可执行文件时，按官方默认
 * 安装目录回退探测；显式路径或已存在于 {@code PATH} 的命令保持原样。</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
public final class AntigravityExecutableResolver {

    private static final String BARE_EXECUTABLE = "agy";
    private static final String MACOS_APP_HELPER = "/Applications/Gemini.app/Contents/Helpers/agy";

    private AntigravityExecutableResolver() {
    }

    /**
     * 若命令首项为裸 {@code agy}，在 {@code PATH} 缺失时替换为首个存在的官方默认路径。
     *
     * @param command 原始命令 token 列表
     * @return 解析后的命令列表（无需替换时返回原列表）
     */
    public static List<String> resolveCommand(List<String> command) {
        if (command == null || command.isEmpty()) {
            return command;
        }
        String resolved = resolveExecutable(
                command.get(0),
                System.getenv("PATH"),
                Paths.get(System.getProperty("user.home", "")),
                Collections.singletonList(Paths.get(MACOS_APP_HELPER)));
        if (resolved.equals(command.get(0))) {
            return command;
        }
        List<String> updated = new ArrayList<String>(command);
        updated.set(0, resolved);
        return Collections.unmodifiableList(updated);
    }

    static String resolveExecutable(String executable,
                                    String pathEnv,
                                    Path userHome,
                                    List<Path> platformCandidates) {
        if (!BARE_EXECUTABLE.equals(executable)) {
            return executable;
        }
        if (existsOnPath(pathEnv)) {
            return executable;
        }
        Path found = firstExecutable(defaultCandidates(userHome, platformCandidates));
        return found == null ? executable : found.toAbsolutePath().toString();
    }

    private static boolean existsOnPath(String pathEnv) {
        if (pathEnv == null || pathEnv.isBlank()) {
            return false;
        }
        String[] segments = pathEnv.split(java.util.regex.Pattern.quote(File.pathSeparator));
        for (String segment : segments) {
            if (segment == null || segment.isBlank()) {
                continue;
            }
            Path candidate = Paths.get(segment.trim()).resolve(BARE_EXECUTABLE);
            if (isExecutableFile(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static List<Path> defaultCandidates(Path userHome, List<Path> platformCandidates) {
        List<Path> candidates = new ArrayList<Path>();
        if (userHome != null && !userHome.toString().isBlank()) {
            candidates.add(userHome.resolve(".gemini/bin/agy"));
            candidates.add(userHome.resolve(".gemini/antigravity/bin/agy"));
        }
        if (platformCandidates != null) {
            candidates.addAll(platformCandidates);
        }
        return candidates;
    }

    private static Path firstExecutable(List<Path> candidates) {
        for (Path candidate : candidates) {
            if (isExecutableFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean isExecutableFile(Path candidate) {
        return candidate != null
                && Files.isRegularFile(candidate)
                && Files.isExecutable(candidate);
    }
}
