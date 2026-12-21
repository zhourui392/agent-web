package com.example.agentweb.domain.runtime;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Runtime 命令语义分类，把原始命令归入可安全展示的类别。
 *
 * <p>本对象不保留原始命令，避免后续事件、日志或 API 误透传其中的路径和 Secret。
 * 分类结果仅供前端展示测试/构建/检查进度与审计归类，不做命令拦截。</p>
 *
 * @author alex
 * @since 2026-08-01
 */
public final class RuntimeCommandPolicy {

    private static final int MAX_COMMAND_INSPECTION_LENGTH = 65_536;
    private static final int EXE_SUFFIX_LENGTH = 4;
    private static final Set<String> PACKAGE_RUNNERS = set(
            "mvn", "mvnw", "gradle", "gradlew", "npm", "pnpm", "yarn", "cargo", "go");
    private static final Set<String> STANDALONE_TEST_PROGRAMS = set(
            "pytest", "vitest", "playwright", "jest", "mocha", "fast-test", "fast-test.py");
    private static final Set<String> TEST_TOKENS = set(
            "test", "tests", "verify", "pytest", "vitest", "playwright",
            "surefire:test", "jest", "mocha");
    private static final Set<String> STANDALONE_LINT_PROGRAMS = set(
            "eslint", "checkstyle", "spotbugs", "ruff", "flake8", "mypy",
            "golangci-lint", "clippy");
    private static final Set<String> LINT_TOKENS = set("lint", "typecheck", "check");
    private static final Set<String> STANDALONE_BUILD_PROGRAMS = set(
            "vite", "webpack", "esbuild", "rollup");
    private static final Set<String> BUILD_TOKENS = set(
            "package", "install", "build", "assemble", "compile");

    private RuntimeCommandPolicy() {
    }

    /**
     * Returns a command policy classifier instance.
     *
     * @return classifier instance
     */
    public static RuntimeCommandPolicy classify() {
        return new RuntimeCommandPolicy();
    }

    /**
     * Classifies a raw shell command using priority {@code TEST > LINT > BUILD > GIT > SHELL}.
     *
     * @param rawCommand raw command text
     * @return command classification assessment
     */
    public RuntimeCommandAssessment assess(String rawCommand) {
        List<String> tokens = tokenize(rawCommand);
        if (isTest(tokens)) {
            return RuntimeCommandAssessment.of(RuntimeCommandClass.TEST);
        }
        if (isLint(tokens)) {
            return RuntimeCommandAssessment.of(RuntimeCommandClass.LINT);
        }
        if (isBuild(tokens)) {
            return RuntimeCommandAssessment.of(RuntimeCommandClass.BUILD);
        }
        if (containsProgram(tokens, "git")) {
            return RuntimeCommandAssessment.of(RuntimeCommandClass.GIT);
        }
        return RuntimeCommandAssessment.of(RuntimeCommandClass.SHELL);
    }

    private boolean isTest(List<String> tokens) {
        if (containsAnyProgram(tokens, STANDALONE_TEST_PROGRAMS)) {
            return true;
        }
        if (isNodeTest(tokens) || isRuntimeSubcommandTest(tokens)) {
            return true;
        }
        return matchesRunnerTokens(tokens, TEST_TOKENS);
    }

    private boolean isNodeTest(List<String> tokens) {
        for (int index = 0; index < tokens.size(); index++) {
            String prog = program(tokens.get(index));
            if ("node".equals(prog) && containsAfter(tokens, index, set("--test"))) {
                return true;
            }
        }
        return false;
    }

    private boolean isRuntimeSubcommandTest(List<String> tokens) {
        for (int index = 0; index < tokens.size(); index++) {
            String prog = program(tokens.get(index));
            if (("bun".equals(prog) || "deno".equals(prog))
                    && containsAfter(tokens, index, set("test"))) {
                return true;
            }
        }
        return false;
    }

    private boolean isLint(List<String> tokens) {
        if (containsAnyProgram(tokens, STANDALONE_LINT_PROGRAMS)) {
            return true;
        }
        if (containsTscNoEmit(tokens)) {
            return true;
        }
        return matchesRunnerTokens(tokens, LINT_TOKENS);
    }

    private boolean isBuild(List<String> tokens) {
        if (containsAnyProgram(tokens, STANDALONE_BUILD_PROGRAMS)) {
            return true;
        }
        if (containsProgram(tokens, "tsc") && !tokens.contains("--noemit")) {
            return true;
        }
        return matchesRunnerTokens(tokens, BUILD_TOKENS);
    }

    private boolean containsTscNoEmit(List<String> tokens) {
        return containsProgram(tokens, "tsc") && tokens.contains("--noemit");
    }

    private boolean matchesRunnerTokens(List<String> tokens, Set<String> expectedTokens) {
        for (int index = 0; index < tokens.size(); index++) {
            if (PACKAGE_RUNNERS.contains(program(tokens.get(index)))
                    && containsAfter(tokens, index, expectedTokens)) {
                return true;
            }
        }
        return false;
    }

    private boolean containsAnyProgram(List<String> tokens, Set<String> expected) {
        for (String token : tokens) {
            if (expected.contains(program(token))) {
                return true;
            }
        }
        return false;
    }

    private boolean containsProgram(List<String> tokens, String expected) {
        for (String token : tokens) {
            if (expected.equals(program(token))) {
                return true;
            }
        }
        return false;
    }

    private boolean containsAfter(List<String> tokens, int index, Set<String> expected) {
        for (int cursor = index + 1; cursor < tokens.size(); cursor++) {
            if (expected.contains(tokens.get(cursor))) {
                return true;
            }
        }
        return false;
    }

    private String program(String token) {
        String normalized = token.replace('\\', '/');
        int separator = normalized.lastIndexOf('/');
        String basename = separator < 0 ? normalized : normalized.substring(separator + 1);
        if (basename.endsWith(".exe")) {
            return basename.substring(0, basename.length() - EXE_SUFFIX_LENGTH);
        }
        return basename;
    }

    private List<String> tokenize(String rawCommand) {
        if (rawCommand == null || rawCommand.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String bounded = rawCommand.length() > MAX_COMMAND_INSPECTION_LENGTH
                ? rawCommand.substring(0, MAX_COMMAND_INSPECTION_LENGTH)
                : rawCommand;
        String normalized = bounded.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s;|&()<>\\\"'`]+", " ");
        String[] split = normalized.trim().split(" +");
        if (split.length == 1 && split[0].isEmpty()) {
            return Collections.emptyList();
        }
        return Arrays.asList(split);
    }

    private static Set<String> set(String... values) {
        return Collections.unmodifiableSet(new LinkedHashSet<String>(Arrays.asList(values)));
    }
}
