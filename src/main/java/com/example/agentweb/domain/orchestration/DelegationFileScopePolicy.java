package com.example.agentweb.domain.orchestration;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Immutable path boundary contract enforced on isolated write delegations
 * (analogous to {@code agent-scope.json}).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Getter
@EqualsAndHashCode
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonDeserialize(builder = DelegationFileScopePolicy.Builder.class)
public final class DelegationFileScopePolicy {

    /** Maximum allowed or denied path rules per delegation. */
    public static final int MAX_RULES = 30;
    private static final int MAX_RULE_LENGTH = 260;
    private static final int GLOBSTAR_SLASH_LEN = 3;
    private static final int GLOBSTAR_LEN = 2;

    private final List<String> allowedPaths;
    private final List<String> deniedPaths;
    private final boolean enforced;

    private DelegationFileScopePolicy(Builder builder) {
        this.allowedPaths = normalizeRules(builder.allowedPaths, "allowedPaths");
        this.deniedPaths = normalizeRules(builder.deniedPaths, "deniedPaths");
        this.enforced = builder.enforced;
    }

    /**
     * Creates a new builder.
     *
     * @return builder instance
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns whether at least one allow or deny rule is configured.
     *
     * @return {@code true} when non-empty
     */
    public boolean hasRules() {
        return !allowedPaths.isEmpty() || !deniedPaths.isEmpty();
    }

    /**
     * Evaluates changed repository files against {@code deniedPaths} and {@code allowedPaths}.
     *
     * @param repoRelPath  relative repository path ({@code "."} for single repo)
     * @param changedFiles relative changed file paths inside the repository
     * @return violating file paths prefixed with {@code repoRelPath/} when multi-repo
     */
    public List<String> findViolations(String repoRelPath, List<String> changedFiles) {
        if (!hasRules() || changedFiles == null || changedFiles.isEmpty()) {
            return Collections.emptyList();
        }
        String normalizedRepo = normalizePath(repoRelPath);
        List<String> violations = new ArrayList<>();
        for (String rawFile : changedFiles) {
            String file = normalizePath(rawFile);
            if (file.isEmpty()) {
                continue;
            }
            String prefixed = isMultiRepo(normalizedRepo) ? normalizedRepo + "/" + file : file;
            if (isDenied(file, prefixed) || isOutsideAllowed(file, prefixed)) {
                violations.add(prefixed);
            }
        }
        return Collections.unmodifiableList(violations);
    }

    /**
     * Renders a compact prompt contract block informing the child role of its write bounds.
     *
     * @return contract text, or empty string when no rules exist
     */
    public String toPromptContract() {
        if (!hasRules()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<file_scope_contract>\n");
        sb.append("enforced: ").append(enforced).append('\n');
        if (!allowedPaths.isEmpty()) {
            sb.append("allowed_write_paths: ").append(String.join(", ", allowedPaths)).append('\n');
        }
        if (!deniedPaths.isEmpty()) {
            sb.append("denied_paths: ").append(String.join(", ", deniedPaths)).append('\n');
        }
        sb.append("Only modify files matching allowed_write_paths and never touch denied_paths.\n");
        sb.append("</file_scope_contract>\n\n");
        return sb.toString();
    }

    private boolean isDenied(String file, String prefixed) {
        return matchesAny(deniedPaths, file, prefixed);
    }

    private boolean isOutsideAllowed(String file, String prefixed) {
        if (allowedPaths.isEmpty()) {
            return false;
        }
        return !matchesAny(allowedPaths, file, prefixed);
    }

    private boolean matchesAny(List<String> rules, String file, String prefixed) {
        for (String rule : rules) {
            if (matchesRule(rule, file) || (!prefixed.equals(file) && matchesRule(rule, prefixed))) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesRule(String rule, String path) {
        if (".".equals(rule) || "**".equals(rule)) {
            return true;
        }
        String cleaned = rule.endsWith("/") ? rule.substring(0, rule.length() - 1) : rule;
        if (!containsGlob(cleaned)) {
            return path.equals(cleaned) || path.startsWith(cleaned + "/");
        }
        return globToPattern(cleaned).matcher(path).matches();
    }

    private static boolean containsGlob(String value) {
        return value.indexOf('*') >= 0 || value.indexOf('?') >= 0;
    }

    private static Pattern globToPattern(String glob) {
        StringBuilder regex = new StringBuilder("^");
        int i = 0;
        while (i < glob.length()) {
            char ch = glob.charAt(i);
            if (isGlobStar(glob, i)) {
                boolean followedBySlash = i + GLOBSTAR_LEN < glob.length()
                        && glob.charAt(i + GLOBSTAR_LEN) == '/';
                regex.append(followedBySlash ? "(?:.*/)?" : ".*");
                i += followedBySlash ? GLOBSTAR_SLASH_LEN : GLOBSTAR_LEN;
            } else {
                appendSingleGlobToken(regex, ch);
                i++;
            }
        }
        regex.append('$');
        return Pattern.compile(regex.toString());
    }

    private static boolean isGlobStar(String glob, int index) {
        return glob.charAt(index) == '*'
                && index + 1 < glob.length()
                && glob.charAt(index + 1) == '*';
    }

    private static void appendSingleGlobToken(StringBuilder regex, char ch) {
        if (ch == '*') {
            regex.append("[^/]*");
        } else if (ch == '?') {
            regex.append("[^/]");
        } else {
            appendLiteral(regex, ch);
        }
    }

    private static void appendLiteral(StringBuilder regex, char ch) {
        if (".+^$()[]{}|\\".indexOf(ch) >= 0) {
            regex.append('\\');
        }
        regex.append(ch);
    }

    private static boolean isMultiRepo(String repoRelPath) {
        return !repoRelPath.isEmpty() && !".".equals(repoRelPath);
    }

    private static List<String> normalizeRules(List<String> raw, String field) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String item : raw) {
            String value = normalizePath(item);
            if (value.isEmpty()) {
                continue;
            }
            if (value.length() > MAX_RULE_LENGTH) {
                throw new IllegalArgumentException(field + " entry exceeds max length: " + MAX_RULE_LENGTH);
            }
            if (value.startsWith("/") || value.contains("..")) {
                throw new IllegalArgumentException(field + " entry must be a safe relative path: " + item);
            }
            normalized.add(value);
        }
        if (normalized.size() > MAX_RULES) {
            throw new IllegalArgumentException(field + " exceeds max limit: " + MAX_RULES);
        }
        return Collections.unmodifiableList(new ArrayList<>(normalized));
    }

    private static String normalizePath(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim().replace('\\', '/');
        while (value.startsWith("./")) {
            value = value.substring(GLOBSTAR_LEN);
        }
        return value;
    }

    /**
     * Mutable builder for {@link DelegationFileScopePolicy} (used by Jackson as well).
     *
     * @author zhourui
     * @since 2026-12-20
     */
    @JsonPOJOBuilder(withPrefix = "")
    public static final class Builder {

        private List<String> allowedPaths = Collections.emptyList();
        private List<String> deniedPaths = Collections.emptyList();
        private boolean enforced = true;

        private Builder() {
        }

        /**
         * Sets allowed write path patterns.
         *
         * @param value allowed relative path or glob entries
         * @return this builder
         */
        public Builder allowedPaths(List<String> value) {
            this.allowedPaths = value;
            return this;
        }

        /**
         * Sets denied write path patterns.
         *
         * @param value denied relative path or glob entries
         * @return this builder
         */
        public Builder deniedPaths(List<String> value) {
            this.deniedPaths = value;
            return this;
        }

        /**
         * Sets whether violations block automated integration.
         *
         * @param value {@code true} to enforce on integration
         * @return this builder
         */
        public Builder enforced(boolean value) {
            this.enforced = value;
            return this;
        }

        /**
         * Builds the immutable scope policy.
         *
         * @return validated policy
         */
        public DelegationFileScopePolicy build() {
            return new DelegationFileScopePolicy(this);
        }
    }
}
