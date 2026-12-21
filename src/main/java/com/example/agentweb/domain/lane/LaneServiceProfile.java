package com.example.agentweb.domain.lane;

import lombok.Getter;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reusable Lane service profile defining repository path, base branch, port base,
 * env templates, and tiered verification commands.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Getter
public final class LaneServiceProfile {

    private static final Pattern SERVICE_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]+$");
    private static final Set<String> ALLOWED_KINDS = Set.of("java", "node", "frontend", "generic");
    private static final int MIN_PORT = 1;
    private static final int MAX_PORT = 65535;

    private final String serviceId;
    private final String displayName;
    private final String kind;
    private final String repoPath;
    private final String baseBranch;
    private final Integer portBase;
    private final String envFile;
    private final Map<String, String> envTemplates;
    private final Map<String, String> shellEnvTemplates;
    private final List<String> l0Checks;
    private final List<String> l1Checks;
    private final List<String> l2Checks;
    private final String sharedEnvKey;
    private final boolean enabled;
    private final Instant createdAt;
    private final Instant updatedAt;

    private LaneServiceProfile(Builder builder) {
        this.serviceId = validateServiceId(builder.serviceId);
        this.displayName = requireNonBlank(builder.displayName, "displayName");
        this.kind = normalizeKind(builder.kind);
        this.repoPath = validateRepoPath(builder.repoPath);
        this.baseBranch = requireNonBlank(builder.baseBranch == null ? "master" : builder.baseBranch, "baseBranch");
        this.portBase = validatePortBase(builder.portBase);
        this.envFile = validateEnvFile(builder.envFile);
        this.envTemplates = copyStringMap(builder.envTemplates);
        this.shellEnvTemplates = copyStringMap(builder.shellEnvTemplates);
        this.l0Checks = copyStringList(builder.l0Checks);
        this.l1Checks = copyStringList(builder.l1Checks);
        this.l2Checks = copyStringList(builder.l2Checks);
        this.sharedEnvKey = blankToNull(builder.sharedEnvKey);
        this.enabled = builder.enabled;
        this.createdAt = Objects.requireNonNull(builder.createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(builder.updatedAt, "updatedAt must not be null");
    }

    /**
     * Creates a new builder for {@link LaneServiceProfile}.
     *
     * @return builder instance
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Computes the offset port for the given lane slot ({@code portBase + slot * 10}).
     *
     * @param slot lane slot ({@code >= 1})
     * @return offset port, or {@code null} when this service has no listening port
     */
    public Integer computePort(int slot) {
        if (slot < 1) {
            throw new IllegalArgumentException("slot must be >= 1: " + slot);
        }
        return portBase == null ? null : portBase + slot * LaneWorkspace.SLOT_PORT_STRIDE;
    }

    /**
     * Normalizes a raw kind string into one of {@code java}, {@code node}, {@code frontend}, or {@code generic}.
     *
     * @param rawKind raw service kind
     * @return normalized kind
     */
    public static String normalizeKind(String rawKind) {
        if (rawKind == null || rawKind.isBlank()) {
            return "generic";
        }
        String lower = rawKind.trim().toLowerCase(Locale.ROOT);
        return ALLOWED_KINDS.contains(lower) ? lower : "generic";
    }

    private static String validateServiceId(String raw) {
        String trimmed = requireNonBlank(raw, "serviceId");
        if (!SERVICE_ID_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("Invalid serviceId: " + raw);
        }
        return trimmed;
    }

    private static String validateRepoPath(String raw) {
        String trimmed = requireNonBlank(raw, "repoPath");
        if (!trimmed.startsWith("/")) {
            throw new IllegalArgumentException("repoPath must be absolute: " + raw);
        }
        return trimmed;
    }

    private static Integer validatePortBase(Integer portBase) {
        if (portBase == null) {
            return null;
        }
        if (portBase < MIN_PORT || portBase > MAX_PORT) {
            throw new IllegalArgumentException("portBase out of range (1-65535): " + portBase);
        }
        return portBase;
    }

    private static String validateEnvFile(String raw) {
        String trimmed = blankToNull(raw);
        if (trimmed == null) {
            return null;
        }
        String normalized = trimmed.replace('\\', '/');
        if (normalized.startsWith("/") || normalized.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("envFile must be a safe relative path: " + raw);
        }
        for (String segment : normalized.split("/")) {
            if ("..".equals(segment)) {
                throw new IllegalArgumentException("envFile must not traverse directories: " + raw);
            }
        }
        return normalized;
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private static Map<String, String> copyStringMap(Map<String, String> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : source.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null) {
                copy.put(entry.getKey().trim(), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private static List<String> copyStringList(List<String> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return source.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /**
     * Fluent builder for {@link LaneServiceProfile}.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    @Getter
    public static final class Builder {

        private String serviceId;
        private String displayName;
        private String kind = "generic";
        private String repoPath;
        private String baseBranch = "master";
        private Integer portBase;
        private String envFile;
        private Map<String, String> envTemplates;
        private Map<String, String> shellEnvTemplates;
        private List<String> l0Checks;
        private List<String> l1Checks;
        private List<String> l2Checks;
        private String sharedEnvKey;
        private boolean enabled = true;
        private Instant createdAt;
        private Instant updatedAt;

        /**
         * Sets {@code serviceId}.
         *
         * @param value service identifier
         * @return this builder
         */
        public Builder serviceId(String value) {
            this.serviceId = value;
            return this;
        }

        /**
         * Sets {@code displayName}.
         *
         * @param value display name
         * @return this builder
         */
        public Builder displayName(String value) {
            this.displayName = value;
            return this;
        }

        /**
         * Sets {@code kind}.
         *
         * @param value service kind
         * @return this builder
         */
        public Builder kind(String value) {
            this.kind = value;
            return this;
        }

        /**
         * Sets {@code repoPath}.
         *
         * @param value absolute repository path
         * @return this builder
         */
        public Builder repoPath(String value) {
            this.repoPath = value;
            return this;
        }

        /**
         * Sets {@code baseBranch}.
         *
         * @param value base branch reference
         * @return this builder
         */
        public Builder baseBranch(String value) {
            this.baseBranch = value;
            return this;
        }

        /**
         * Sets {@code portBase}.
         *
         * @param value optional base port
         * @return this builder
         */
        public Builder portBase(Integer value) {
            this.portBase = value;
            return this;
        }

        /**
         * Sets {@code envFile}.
         *
         * @param value relative env file path
         * @return this builder
         */
        public Builder envFile(String value) {
            this.envFile = value;
            return this;
        }

        /**
         * Sets {@code envTemplates}.
         *
         * @param value env template map
         * @return this builder
         */
        public Builder envTemplates(Map<String, String> value) {
            this.envTemplates = value;
            return this;
        }

        /**
         * Sets {@code shellEnvTemplates}.
         *
         * @param value shell env template map
         * @return this builder
         */
        public Builder shellEnvTemplates(Map<String, String> value) {
            this.shellEnvTemplates = value;
            return this;
        }

        /**
         * Sets {@code l0Checks}.
         *
         * @param value L0 commands
         * @return this builder
         */
        public Builder l0Checks(List<String> value) {
            this.l0Checks = value;
            return this;
        }

        /**
         * Sets {@code l1Checks}.
         *
         * @param value L1 commands
         * @return this builder
         */
        public Builder l1Checks(List<String> value) {
            this.l1Checks = value;
            return this;
        }

        /**
         * Sets {@code l2Checks}.
         *
         * @param value L2 commands
         * @return this builder
         */
        public Builder l2Checks(List<String> value) {
            this.l2Checks = value;
            return this;
        }

        /**
         * Sets {@code sharedEnvKey}.
         *
         * @param value L2 shared environment lock key
         * @return this builder
         */
        public Builder sharedEnvKey(String value) {
            this.sharedEnvKey = value;
            return this;
        }

        /**
         * Sets {@code enabled}.
         *
         * @param value enabled flag
         * @return this builder
         */
        public Builder enabled(boolean value) {
            this.enabled = value;
            return this;
        }

        /**
         * Sets {@code createdAt}.
         *
         * @param value creation timestamp
         * @return this builder
         */
        public Builder createdAt(Instant value) {
            this.createdAt = value;
            return this;
        }

        /**
         * Sets {@code updatedAt}.
         *
         * @param value update timestamp
         * @return this builder
         */
        public Builder updatedAt(Instant value) {
            this.updatedAt = value;
            return this;
        }

        /**
         * Builds and validates the profile.
         *
         * @return validated profile instance
         */
        public LaneServiceProfile build() {
            return new LaneServiceProfile(this);
        }
    }
}
