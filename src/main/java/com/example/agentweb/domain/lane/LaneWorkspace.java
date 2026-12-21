package com.example.agentweb.domain.lane;

import lombok.Getter;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Aggregate root managing a task's isolated slot, {@code vibe-tag}, port map,
 * and multi-repository integration worktrees.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Getter
public final class LaneWorkspace {

    public static final int SLOT_PORT_STRIDE = 10;
    public static final String VIBE_TAG_PREFIX = "vv-";
    public static final String BRANCH_PREFIX = "feature/";
    private static final int MAX_SLUG_LENGTH = 48;
    private static final Pattern NON_SLUG_CHARS = Pattern.compile("[^a-z0-9-]+");
    private static final Pattern MULTI_DASH = Pattern.compile("-{2,}");

    private final String laneId;
    private final String planId;
    private final String ownerUserId;
    private final String laneSlug;
    private final int slot;
    private final String vibeTag;
    private final Instant createdAt;

    private LaneStatus status;
    private Map<String, Integer> allocatedPorts;
    private List<LaneRepoWorktree> repos;
    private String errorMessage;
    private long version;
    private long loadedVersion;
    private Instant updatedAt;
    private Instant releasedAt;

    private LaneWorkspace(Builder builder) {
        this.laneId = requireNonBlank(builder.laneId, "laneId");
        this.planId = requireNonBlank(builder.planId, "planId");
        this.ownerUserId = requireNonBlank(builder.ownerUserId, "ownerUserId");
        this.laneSlug = normalizeSlug(builder.laneSlug);
        if (builder.slot < 1) {
            throw new IllegalArgumentException("slot must be >= 1: " + builder.slot);
        }
        this.slot = builder.slot;
        this.vibeTag = (builder.vibeTag == null || builder.vibeTag.isBlank())
                ? buildVibeTag(this.laneSlug) : builder.vibeTag.trim();
        this.status = builder.status == null ? LaneStatus.PROVISIONING : builder.status;
        this.allocatedPorts = copyPorts(builder.allocatedPorts);
        this.repos = builder.repos == null ? List.of() : List.copyOf(builder.repos);
        this.errorMessage = blankToNull(builder.errorMessage);
        this.version = Math.max(0L, builder.version);
        this.loadedVersion = this.version;
        this.createdAt = Objects.requireNonNull(builder.createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(builder.updatedAt, "updatedAt must not be null");
        this.releasedAt = builder.releasedAt;
    }

    /**
     * Reserves a new lane in {@link LaneStatus#PROVISIONING} before socket probing or Git I/O.
     *
     * @param spec reservation parameters
     * @param now  creation timestamp
     * @return new aggregate in {@link LaneStatus#PROVISIONING}
     */
    public static LaneWorkspace reserve(ReserveSpec spec, Instant now) {
        Objects.requireNonNull(spec, "spec must not be null");
        String slug = normalizeSlug(spec.rawSlug());
        return builder()
                .laneId(spec.laneId())
                .planId(spec.planId())
                .ownerUserId(spec.ownerUserId())
                .laneSlug(slug)
                .slot(spec.slot())
                .vibeTag(buildVibeTag(slug))
                .status(LaneStatus.PROVISIONING)
                .allocatedPorts(spec.allocatedPorts())
                .repos(List.of())
                .version(0L)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    /**
     * Creates a new builder for {@link LaneWorkspace}.
     *
     * @return builder instance
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Computes the slot-offset port using {@code portBase + slot * 10}.
     *
     * @param portBase base port
     * @param slot     lane slot ({@code >= 1})
     * @return offset port
     */
    public static int computePort(int portBase, int slot) {
        if (slot < 1) {
            throw new IllegalArgumentException("slot must be >= 1: " + slot);
        }
        return portBase + slot * SLOT_PORT_STRIDE;
    }

    /**
     * Formats the canonical vibe-tag {@code vv-<laneSlug>}.
     *
     * @param laneSlug lane slug seed
     * @return vibe-tag
     */
    public static String buildVibeTag(String laneSlug) {
        return VIBE_TAG_PREFIX + normalizeSlug(laneSlug);
    }

    /**
     * Formats the canonical integration branch name {@code feature/<laneSlug>}.
     *
     * @param laneSlug lane slug seed
     * @return integration branch name
     */
    public static String buildBranchName(String laneSlug) {
        return BRANCH_PREFIX + normalizeSlug(laneSlug);
    }

    /**
     * Normalizes an arbitrary identifier into a safe lowercase Git branch/directory slug.
     *
     * @param raw raw slug seed
     * @return safe non-empty slug
     */
    public static String normalizeSlug(String raw) {
        String source = requireNonBlank(raw, "laneSlug").toLowerCase(Locale.ROOT);
        String cleaned = MULTI_DASH.matcher(NON_SLUG_CHARS.matcher(source).replaceAll("-")).replaceAll("-");
        cleaned = trimDashes(cleaned);
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException("laneSlug yields empty slug: " + raw);
        }
        if (cleaned.length() > MAX_SLUG_LENGTH) {
            cleaned = trimDashes(cleaned.substring(0, MAX_SLUG_LENGTH));
        }
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException("laneSlug yields empty slug: " + raw);
        }
        return cleaned;
    }

    /**
     * Transitions the lane from {@link LaneStatus#PROVISIONING} to {@link LaneStatus#ACTIVE}.
     *
     * @param provisionedRepos created worktree descriptors
     * @param finalPorts       verified allocated ports
     * @param now              transition timestamp
     */
    public void activate(List<LaneRepoWorktree> provisionedRepos,
                         Map<String, Integer> finalPorts,
                         Instant now) {
        transitionTo(LaneStatus.ACTIVE, now);
        this.repos = provisionedRepos == null ? List.of() : List.copyOf(provisionedRepos);
        if (finalPorts != null) {
            this.allocatedPorts = copyPorts(finalPorts);
        }
        this.errorMessage = null;
    }

    /**
     * Transitions the lane from {@link LaneStatus#PROVISIONING} to {@link LaneStatus#FAILED_ROLLBACK}.
     *
     * @param message failure summary
     * @param now     transition timestamp
     */
    public void markFailedRollback(String message, Instant now) {
        transitionTo(LaneStatus.FAILED_ROLLBACK, now);
        this.errorMessage = blankToNull(message);
        this.releasedAt = now;
    }

    /**
     * Transitions the lane from {@link LaneStatus#ACTIVE} to {@link LaneStatus#INTEGRATING}.
     *
     * @param now transition timestamp
     */
    public void markIntegrating(Instant now) {
        transitionTo(LaneStatus.INTEGRATING, now);
    }

    /**
     * Reverts the lane from {@link LaneStatus#INTEGRATING} back to {@link LaneStatus#ACTIVE}.
     *
     * @param message reason for aborting integration
     * @param now     transition timestamp
     */
    public void revertToActive(String message, Instant now) {
        transitionTo(LaneStatus.ACTIVE, now);
        this.errorMessage = blankToNull(message);
    }

    /**
     * Transitions the lane to {@link LaneStatus#RELEASING}.
     *
     * @param now transition timestamp
     */
    public void markReleasing(Instant now) {
        transitionTo(LaneStatus.RELEASING, now);
    }

    /**
     * Transitions the lane from {@link LaneStatus#RELEASING} to {@link LaneStatus#RELEASED}.
     *
     * @param now transition timestamp
     */
    public void markReleased(Instant now) {
        transitionTo(LaneStatus.RELEASED, now);
        this.releasedAt = now;
    }

    /**
     * Ensures this lane is currently {@link LaneStatus#ACTIVE}.
     */
    public void requireActive() {
        if (status != LaneStatus.ACTIVE) {
            throw new IllegalStateException("Lane " + laneId + " is not ACTIVE (status=" + status + ")");
        }
    }

    /**
     * Checks ownership against the given user identifier.
     *
     * @param userId candidate user ID
     * @return {@code true} if owned by {@code userId}
     */
    public boolean isOwnedBy(String userId) {
        return userId != null && ownerUserId.equals(userId);
    }

    /**
     * Checks whether this lane references the given service ID.
     *
     * @param serviceId service identifier
     * @return {@code true} if referenced by ports or repository worktrees
     */
    public boolean referencesService(String serviceId) {
        if (serviceId == null || serviceId.isBlank()) {
            return false;
        }
        return allocatedPorts.containsKey(serviceId)
                || repos.stream().anyMatch(repo -> serviceId.equals(repo.getServiceId()));
    }

    /**
     * Finds a repository worktree by service ID.
     *
     * @param serviceId service identifier
     * @return matching repository worktree if present
     */
    public Optional<LaneRepoWorktree> findRepo(String serviceId) {
        return repos.stream().filter(repo -> repo.getServiceId().equals(serviceId)).findFirst();
    }

    /**
     * Returns the canonical integration branch name for this lane.
     *
     * @return {@code feature/<laneSlug>}
     */
    public String branchName() {
        return buildBranchName(laneSlug);
    }

    /**
     * Synchronizes the optimistic-lock baseline after a successful persistence update.
     */
    public void markPersisted() {
        this.loadedVersion = this.version;
    }

    private void transitionTo(LaneStatus target, Instant now) {
        if (!status.canTransitionTo(target)) {
            throw new IllegalStateException(
                    "Invalid lane transition for " + laneId + ": " + status + " -> " + target);
        }
        this.status = target;
        this.version += 1;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    private static Map<String, Integer> copyPorts(Map<String, Integer> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Integer> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : source.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private static String trimDashes(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && value.charAt(start) == '-') {
            start++;
        }
        while (end > start && value.charAt(end - 1) == '-') {
            end--;
        }
        return value.substring(start, end);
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

    /**
     * Parameter object for reserving a new {@link LaneWorkspace}.
     *
     * @param laneId         unique lane ID
     * @param planId         owning orchestration plan ID
     * @param ownerUserId    owning user ID
     * @param rawSlug        slug seed
     * @param slot           minimum free slot ({@code >= 1})
     * @param allocatedPorts planned port map keyed by service ID
     * @author zhourui
     * @since 2026-12-20
     */
    public record ReserveSpec(String laneId, String planId, String ownerUserId,
                              String rawSlug, int slot, Map<String, Integer> allocatedPorts) {
    }

    /**
     * Fluent builder for reconstituting or reserving {@link LaneWorkspace}.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    public static final class Builder {
        private String laneId;
        private String planId;
        private String ownerUserId;
        private String laneSlug;
        private int slot;
        private String vibeTag;
        private LaneStatus status = LaneStatus.PROVISIONING;
        private Map<String, Integer> allocatedPorts;
        private List<LaneRepoWorktree> repos;
        private String errorMessage;
        private long version;
        private Instant createdAt;
        private Instant updatedAt;
        private Instant releasedAt;

        /** Sets laneId.
         * @param value lane ID
         * @return this builder */
        public Builder laneId(String value) { this.laneId = value; return this; }
        /** Sets planId.
         * @param value plan ID
         * @return this builder */
        public Builder planId(String value) { this.planId = value; return this; }
        /** Sets ownerUserId.
         * @param value owner user ID
         * @return this builder */
        public Builder ownerUserId(String value) { this.ownerUserId = value; return this; }
        /** Sets laneSlug.
         * @param value slug seed
         * @return this builder */
        public Builder laneSlug(String value) { this.laneSlug = value; return this; }
        /** Sets slot.
         * @param value slot number
         * @return this builder */
        public Builder slot(int value) { this.slot = value; return this; }
        /** Sets vibeTag.
         * @param value vibe-tag
         * @return this builder */
        public Builder vibeTag(String value) { this.vibeTag = value; return this; }
        /** Sets status.
         * @param value lifecycle status
         * @return this builder */
        public Builder status(LaneStatus value) { this.status = value; return this; }
        /** Sets allocatedPorts.
         * @param value port map
         * @return this builder */
        public Builder allocatedPorts(Map<String, Integer> value) { this.allocatedPorts = value; return this; }
        /** Sets repos.
         * @param value repository worktrees
         * @return this builder */
        public Builder repos(List<LaneRepoWorktree> value) { this.repos = value; return this; }
        /** Sets errorMessage.
         * @param value failure message
         * @return this builder */
        public Builder errorMessage(String value) { this.errorMessage = value; return this; }
        /** Sets version.
         * @param value optimistic lock version
         * @return this builder */
        public Builder version(long value) { this.version = value; return this; }
        /** Sets createdAt.
         * @param value creation timestamp
         * @return this builder */
        public Builder createdAt(Instant value) { this.createdAt = value; return this; }
        /** Sets updatedAt.
         * @param value update timestamp
         * @return this builder */
        public Builder updatedAt(Instant value) { this.updatedAt = value; return this; }
        /** Sets releasedAt.
         * @param value release timestamp
         * @return this builder */
        public Builder releasedAt(Instant value) { this.releasedAt = value; return this; }
        /** Builds and validates the aggregate.
         * @return lane workspace instance */
        public LaneWorkspace build() { return new LaneWorkspace(this); }
    }
}
