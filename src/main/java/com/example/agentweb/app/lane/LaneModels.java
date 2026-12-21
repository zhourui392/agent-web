package com.example.agentweb.app.lane;

import com.example.agentweb.domain.lane.LaneRepoWorktree;
import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.lane.LaneWorkspace;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Shared DTOs, commands, and view models for the {@code lane} application layer.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public final class LaneModels {

    private LaneModels() {
    }

    /**
     * Request to allocate and initialize a task-scoped Lane.
     *
     * @param planId         owning orchestration plan ID
     * @param ownerUserId    owning user ID
     * @param laneSlugSeed   preferred slug seed (normalized by {@link LaneWorkspace#normalizeSlug(String)})
     * @param targetServices registered service IDs (may be empty for unregistered single-repo mode)
     * @param workspaceRoot  fallback single-repo absolute path when {@code targetServices} is empty
     * @param baseBranch     optional fallback base branch for unregistered single-repo mode
     * @author zhourui
     * @since 2026-12-20
     */
    public record AllocateLaneRequest(String planId,
                                      String ownerUserId,
                                      String laneSlugSeed,
                                      List<String> targetServices,
                                      String workspaceRoot,
                                      String baseBranch) {
    }

    /**
     * Request to allocate a secondary unit worktree branched from Lane integration HEAD.
     *
     * @param laneId    owning lane ID
     * @param serviceId target repository service ID
     * @param unitId    task unit identifier
     * @param attemptNo attempt number ({@code >= 1})
     * @author zhourui
     * @since 2026-12-20
     */
    public record AllocateUnitWorktreeRequest(String laneId, String serviceId, String unitId, int attemptNo) {
    }

    /**
     * Request to merge a secondary unit worktree back into its lane integration branch.
     *
     * @param laneId        owning lane ID
     * @param serviceId     target repository service ID
     * @param unitWorktree  secondary unit worktree to integrate
     * @param commitMessage merge/snapshot commit message
     * @param actorUserId   acting user ID for Git commit identity
     * @author zhourui
     * @since 2026-12-20
     */
    public record IntegrateUnitWorktreeRequest(String laneId,
                                               String serviceId,
                                               SecondaryUnitWorktree unitWorktree,
                                               String commitMessage,
                                               String actorUserId) {
    }

    /**
     * Request to remove a secondary unit worktree.
     *
     * @param laneId       owning lane ID
     * @param serviceId    target repository service ID
     * @param unitWorktree secondary unit worktree to clean up
     * @author zhourui
     * @since 2026-12-20
     */
    public record CleanupUnitWorktreeRequest(String laneId, String serviceId, SecondaryUnitWorktree unitWorktree) {
    }

    /**
     * Short-lived secondary worktree cut from a lane integration branch.
     *
     * @param laneId       owning lane ID
     * @param serviceId    repository service ID
     * @param unitId       task unit ID
     * @param attemptNo    execution attempt number
     * @param branchName   temporary branch name ({@code wt-unit/...})
     * @param baseCommit   lane HEAD commit when branched
     * @param worktreePath absolute secondary worktree path
     * @author zhourui
     * @since 2026-12-20
     */
    public record SecondaryUnitWorktree(String laneId,
                                        String serviceId,
                                        String unitId,
                                        int attemptNo,
                                        String branchName,
                                        String baseCommit,
                                        String worktreePath) {
    }

    /**
     * Outcome of merging a secondary unit worktree back into its lane integration branch.
     *
     * @param merged        {@code true} when merged cleanly or already integrated
     * @param conflict      {@code true} when merge conflict occurred
     * @param beforeCommit  lane HEAD before merge
     * @param afterCommit   lane HEAD after merge (or {@code null} on conflict/failure)
     * @param conflictFiles conflicting relative paths
     * @param summary       human-readable outcome summary
     * @author zhourui
     * @since 2026-12-20
     */
    public record UnitMergeResult(boolean merged,
                                  boolean conflict,
                                  String beforeCommit,
                                  String afterCommit,
                                  List<String> conflictFiles,
                                  String summary) {
    }

    /**
     * Outcome of sequentially merging one lane repository into its main base branch ({@code --no-ff}, NO push).
     *
     * @param serviceId     repository service ID
     * @param repoPath      canonical main repository path
     * @param baseBranch    target base branch
     * @param merged        {@code true} when merged cleanly or already integrated
     * @param conflict      {@code true} when merge conflict occurred
     * @param rejected      {@code true} when dirty main repo blocked merge
     * @param beforeCommit  main HEAD before merge
     * @param afterCommit   main HEAD after merge (or {@code null} when not merged)
     * @param conflictFiles conflicting file paths
     * @param summary       human-readable summary
     * @author zhourui
     * @since 2026-12-20
     */
    public record LaneMergeToBaseResult(String serviceId,
                                        String repoPath,
                                        String baseBranch,
                                        boolean merged,
                                        boolean conflict,
                                        boolean rejected,
                                        String beforeCommit,
                                        String afterCommit,
                                        List<String> conflictFiles,
                                        String summary) {
    }

    /**
     * Admin upsert command for a {@link LaneServiceProfile}.
     *
     * @param serviceId         unique service ID
     * @param displayName       display name
     * @param kind              {@code java}/{@code node}/{@code frontend}/{@code generic}
     * @param repoPath          absolute repository path inside allowed roots
     * @param baseBranch        base branch ref
     * @param portBase          optional base port
     * @param envFile           optional relative env file path
     * @param envTemplates      env template map
     * @param shellEnvTemplates shell env template map
     * @param l0Checks          L0 commands
     * @param l1Checks          L1 commands
     * @param l2Checks          L2 commands
     * @param sharedEnvKey      optional L2 lock key
     * @param enabled           enabled flag (defaults to {@code true})
     * @author zhourui
     * @since 2026-12-20
     */
    public record LaneServiceUpsertCommand(String serviceId,
                                           String displayName,
                                           String kind,
                                           String repoPath,
                                           String baseBranch,
                                           Integer portBase,
                                           String envFile,
                                           Map<String, String> envTemplates,
                                           Map<String, String> shellEnvTemplates,
                                           List<String> l0Checks,
                                           List<String> l1Checks,
                                           List<String> l2Checks,
                                           String sharedEnvKey,
                                           Boolean enabled) {
    }

    /**
     * Admin request to import service profiles from {@code services.json}.
     *
     * @param servicesJsonPath    optional path inside allowed roots
     * @param servicesJsonContent optional inline JSON content
     * @author zhourui
     * @since 2026-12-20
     */
    public record LaneServiceImportCommand(String servicesJsonPath, String servicesJsonContent) {
    }

    /**
     * Result payload for {@code POST /api/admin/lane-services/import}.
     *
     * @param imported count of inserted profiles
     * @param updated  count of updated profiles
     * @param warnings skipped entries, missing port refs, or modulo-10 collisions
     * @param services current list of all registered profiles
     * @author zhourui
     * @since 2026-12-20
     */
    public record LaneServiceImportResult(int imported,
                                          int updated,
                                          List<String> warnings,
                                          List<LaneServiceProfileView> services) {
    }

    /**
     * View model matching frontend {@code LaneServiceProfileView}.
     *
     * @param serviceId         service ID
     * @param displayName       display name
     * @param kind              normalized kind
     * @param repoPath          absolute repo path
     * @param baseBranch        base branch ref
     * @param portBase          optional base port
     * @param envFile           optional relative env file path
     * @param envTemplates      env template map
     * @param shellEnvTemplates shell env template map
     * @param l0Checks          L0 commands
     * @param l1Checks          L1 commands
     * @param l2Checks          L2 commands
     * @param sharedEnvKey      optional L2 lock key
     * @param enabled           enabled flag
     * @param createdAt         creation epoch millis
     * @param updatedAt         update epoch millis
     * @author zhourui
     * @since 2026-12-20
     */
    public record LaneServiceProfileView(String serviceId,
                                         String displayName,
                                         String kind,
                                         String repoPath,
                                         String baseBranch,
                                         Integer portBase,
                                         String envFile,
                                         Map<String, String> envTemplates,
                                         Map<String, String> shellEnvTemplates,
                                         List<String> l0Checks,
                                         List<String> l1Checks,
                                         List<String> l2Checks,
                                         String sharedEnvKey,
                                         boolean enabled,
                                         long createdAt,
                                         long updatedAt) {

        /**
         * Maps a domain profile to its REST view model.
         *
         * @param profile domain entity
         * @return view model
         */
        public static LaneServiceProfileView from(LaneServiceProfile profile) {
            return new LaneServiceProfileView(
                    profile.getServiceId(), profile.getDisplayName(), profile.getKind(),
                    profile.getRepoPath(), profile.getBaseBranch(), profile.getPortBase(),
                    profile.getEnvFile(), profile.getEnvTemplates(), profile.getShellEnvTemplates(),
                    profile.getL0Checks(), profile.getL1Checks(), profile.getL2Checks(),
                    profile.getSharedEnvKey(), profile.isEnabled(),
                    toMillis(profile.getCreatedAt()), toMillis(profile.getUpdatedAt()));
        }
    }

    /**
     * View model for a lane repository worktree.
     *
     * @param serviceId      service ID
     * @param repoPath       main repo path
     * @param baseRef        base ref
     * @param baseCommit     base commit OID
     * @param branchName     lane integration branch
     * @param worktreePath   disk worktree path
     * @param allocatedPort  optional offset port
     * @param envFileWritten optional env file path written
     * @param envKeys        env keys written
     * @author zhourui
     * @since 2026-12-20
     */
    public record LaneRepoWorktreeView(String serviceId,
                                       String repoPath,
                                       String baseRef,
                                       String baseCommit,
                                       String branchName,
                                       String worktreePath,
                                       Integer allocatedPort,
                                       String envFileWritten,
                                       List<String> envKeys) {

        /**
         * Maps a domain worktree entry to its view model.
         *
         * @param entry domain value object
         * @return view model
         */
        public static LaneRepoWorktreeView from(LaneRepoWorktree entry) {
            return new LaneRepoWorktreeView(
                    entry.getServiceId(), entry.getRepoPath(), entry.getBaseRef(),
                    entry.getBaseCommit(), entry.getBranchName(), entry.getWorktreePath(),
                    entry.getAllocatedPort(), entry.getEnvFileWritten(), entry.getEnvKeys());
        }
    }

    /**
     * View model matching frontend {@code LaneSummaryView} and {@code contract-api-lanes}.
     *
     * @param laneId         lane ID
     * @param planId         owning plan ID
     * @param ownerUserId    owner user ID
     * @param laneSlug       normalized lane slug
     * @param slot           allocated slot
     * @param vibeTag        unique vibe-tag
     * @param status         lifecycle status
     * @param allocatedPorts offset port map
     * @param repos          repository worktree views
     * @param errorMessage   optional error summary
     * @param createdAt      creation epoch millis
     * @param updatedAt      update epoch millis
     * @param releasedAt     optional release epoch millis
     * @author zhourui
     * @since 2026-12-20
     */
    public record LaneWorkspaceView(String laneId,
                                    String planId,
                                    String ownerUserId,
                                    String laneSlug,
                                    int slot,
                                    String vibeTag,
                                    String status,
                                    Map<String, Integer> allocatedPorts,
                                    List<LaneRepoWorktreeView> repos,
                                    String errorMessage,
                                    long createdAt,
                                    long updatedAt,
                                    Long releasedAt) {

        /**
         * Maps a domain lane aggregate to its view model.
         *
         * @param lane domain aggregate
         * @return view model
         */
        public static LaneWorkspaceView from(LaneWorkspace lane) {
            List<LaneRepoWorktreeView> repoViews = lane.getRepos().stream()
                    .map(LaneRepoWorktreeView::from)
                    .toList();
            return new LaneWorkspaceView(
                    lane.getLaneId(), lane.getPlanId(), lane.getOwnerUserId(),
                    lane.getLaneSlug(), lane.getSlot(), lane.getVibeTag(),
                    lane.getStatus().name(), lane.getAllocatedPorts(), repoViews,
                    lane.getErrorMessage(), toMillis(lane.getCreatedAt()),
                    toMillis(lane.getUpdatedAt()),
                    lane.getReleasedAt() == null ? null : lane.getReleasedAt().toEpochMilli());
        }
    }

    private static long toMillis(Instant instant) {
        return instant == null ? 0L : instant.toEpochMilli();
    }
}
