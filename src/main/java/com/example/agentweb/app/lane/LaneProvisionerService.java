package com.example.agentweb.app.lane;

import com.example.agentweb.app.lane.LaneModels.AllocateLaneRequest;
import com.example.agentweb.app.lane.LaneModels.AllocateUnitWorktreeRequest;
import com.example.agentweb.app.lane.LaneModels.CleanupUnitWorktreeRequest;
import com.example.agentweb.app.lane.LaneModels.IntegrateUnitWorktreeRequest;
import com.example.agentweb.app.lane.LaneModels.LaneMergeToBaseResult;
import com.example.agentweb.app.lane.LaneModels.SecondaryUnitWorktree;
import com.example.agentweb.app.lane.LaneModels.UnitMergeResult;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway.AllocateUnitCommand;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway.CleanupUnitCommand;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway.IntegrateUnitCommand;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway.LaneRepoTarget;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway.ProvisionLaneWorktreesCommand;
import com.example.agentweb.domain.lane.LaneConflictException;
import com.example.agentweb.domain.lane.LaneForbiddenException;
import com.example.agentweb.domain.lane.LaneNotFoundException;
import com.example.agentweb.domain.lane.LaneRepoWorktree;
import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.lane.LaneServiceProfileRepository;
import com.example.agentweb.domain.lane.LaneSlotAllocator;
import com.example.agentweb.domain.lane.LaneSlotConflictException;
import com.example.agentweb.domain.lane.LaneStatus;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.domain.lane.LaneWorkspace.ReserveSpec;
import com.example.agentweb.domain.lane.LaneWorkspaceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Coordinates native multi-repository Lane allocation, secondary unit worktrees,
 * local base integration, release, and cross-lane file footprint conflict detection.
 *
 * <p>Strictly separates short SQLite transactions from Socket probing and Git CLI I/O
 * (design principles P2 and P3).</p>
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Service
public class LaneProvisionerService implements LaneProvisioningPort {

    private static final int MAX_SLOT_RESERVE_ATTEMPTS = 8;
    private static final String DEFAULT_BASE_BRANCH = "master";

    private final LaneWorkspaceRepository laneRepository;
    private final LaneServiceProfileRepository profileRepository;
    private final LaneRuntimeAdapters adapters;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    /**
     * Constructs the lane provisioner service.
     *
     * @param laneRepository      lane workspace repository
     * @param profileRepository   service profile repository
     * @param adapters            external port bundle (socket probe, env renderer, Git gateway, path policy)
     * @param transactionTemplate transaction helper for short DB-only sections (nullable in pure unit tests)
     * @param clock               system clock
     */
    public LaneProvisionerService(LaneWorkspaceRepository laneRepository,
                                  LaneServiceProfileRepository profileRepository,
                                  LaneRuntimeAdapters adapters,
                                  TransactionTemplate transactionTemplate,
                                  Clock clock) {
        this.laneRepository = laneRepository;
        this.profileRepository = profileRepository;
        this.adapters = adapters;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    @Override
    public LaneWorkspace allocateLane(AllocateLaneRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("AllocateLaneRequest must not be null");
        }
        List<LaneServiceProfile> profiles = resolveProfiles(request.targetServices());
        String fallbackRepoPath = profiles.isEmpty() ? validateFallbackRepo(request.workspaceRoot()) : null;
        LaneWorkspace reserved = reserveWithRetry(request, profiles);
        try {
            Map<String, Integer> allocatedPorts = reserved.getAllocatedPorts();
            adapters.portProbe().requirePortsAvailable(allocatedPorts);
            List<LaneRepoTarget> targets = buildTargets(request, profiles, fallbackRepoPath, allocatedPorts);
            List<LaneRepoWorktree> provisioned = adapters.worktreeGateway().provisionLaneWorktrees(
                    new ProvisionLaneWorktreesCommand(reserved, targets, allocatedPorts));
            return inTx(() -> {
                reserved.activate(provisioned, allocatedPorts, clock.instant());
                laneRepository.update(reserved);
                return reserved;
            });
        } catch (RuntimeException ex) {
            rollbackFailedReservation(reserved, ex.getMessage());
            throw ex;
        }
    }

    @Override
    public Map<String, String> renderShellEnv(LaneWorkspace lane, String serviceId) {
        if (lane == null || serviceId == null || serviceId.isBlank()) {
            return Map.of();
        }
        return profileRepository.findById(serviceId.trim())
                .map(profile -> adapters.envRenderer().render(
                        profile.getShellEnvTemplates(),
                        lane.getVibeTag(),
                        lane.getAllocatedPorts().get(profile.getServiceId()),
                        lane.getAllocatedPorts()).values())
                .orElseGet(Map::of);
    }

    @Override
    public SecondaryUnitWorktree allocateUnitWorktree(AllocateUnitWorktreeRequest request) {
        LaneWorkspace lane = laneRepository.findById(request.laneId())
                .orElseThrow(() -> new LaneNotFoundException("Lane not found: " + request.laneId()));
        lane.requireActive();
        LaneRepoWorktree repo = requireRepo(lane, request.serviceId());
        return adapters.worktreeGateway().allocateSecondaryUnitWorktree(
                new AllocateUnitCommand(lane, repo, request.unitId(), request.attemptNo()));
    }

    @Override
    public UnitMergeResult integrateUnitWorktree(IntegrateUnitWorktreeRequest request) {
        LaneWorkspace lane = laneRepository.findById(request.laneId())
                .orElseThrow(() -> new LaneNotFoundException("Lane not found: " + request.laneId()));
        lane.requireActive();
        LaneRepoWorktree repo = requireRepo(lane, request.serviceId());
        return adapters.worktreeGateway().integrateUnitIntoLane(new IntegrateUnitCommand(
                lane, repo, request.unitWorktree(), request.commitMessage(), request.actorUserId()));
    }

    @Override
    public void cleanupUnitWorktree(CleanupUnitWorktreeRequest request) {
        LaneWorkspace lane = laneRepository.findById(request.laneId())
                .orElseThrow(() -> new LaneNotFoundException("Lane not found: " + request.laneId()));
        LaneRepoWorktree repo = requireRepo(lane, request.serviceId());
        adapters.worktreeGateway().cleanupSecondaryUnitWorktree(
                new CleanupUnitCommand(lane, repo, request.unitWorktree()));
    }

    @Override
    public List<LaneMergeToBaseResult> mergeLaneToBase(String laneId, String actorUserId, boolean isAdmin) {
        LaneWorkspace lane = requireAccessibleLane(laneId, actorUserId, isAdmin);
        inTx(() -> {
            lane.requireActive();
            lane.markIntegrating(clock.instant());
            laneRepository.update(lane);
            return lane;
        });
        try {
            List<LaneMergeToBaseResult> results = adapters.worktreeGateway().mergeLaneToBase(lane, actorUserId);
            boolean allMerged = results.stream().allMatch(LaneMergeToBaseResult::merged);
            if (!allMerged) {
                String summary = results.stream()
                        .filter(r -> !r.merged())
                        .map(LaneMergeToBaseResult::summary)
                        .findFirst()
                        .orElse("Merge to base did not complete cleanly");
                revertIntegrating(lane, summary);
            }
            return results;
        } catch (RuntimeException ex) {
            revertIntegrating(lane, ex.getMessage());
            throw ex;
        }
    }

    @Override
    public LaneWorkspace releaseLane(String laneId, String actorUserId, boolean isAdmin, boolean force) {
        if (force && !isAdmin) {
            throw new LaneForbiddenException("Only ADMIN may force-release a lane");
        }
        LaneWorkspace lane = requireAccessibleLane(laneId, actorUserId, isAdmin);
        if (lane.getStatus().isTerminal()) {
            return lane;
        }
        if (lane.getStatus() == LaneStatus.PROVISIONING && !force) {
            throw new LaneConflictException("Lane is still PROVISIONING; retry with force as ADMIN");
        }
        inTx(() -> {
            if (lane.getStatus() != LaneStatus.RELEASING) {
                lane.markReleasing(clock.instant());
                laneRepository.update(lane);
            }
            return lane;
        });
        adapters.worktreeGateway().releaseLaneWorktrees(lane, force);
        return inTx(() -> {
            lane.markReleased(clock.instant());
            laneRepository.update(lane);
            return lane;
        });
    }

    @Override
    public List<String> detectFileFootprintConflicts(String excludePlanId,
                                                     List<String> candidateFootprint,
                                                     Map<String, List<String>> activePlanFootprints) {
        if (candidateFootprint == null || candidateFootprint.isEmpty()
                || activePlanFootprints == null || activePlanFootprints.isEmpty()) {
            return List.of();
        }
        List<String> warnings = new ArrayList<>();
        for (LaneWorkspace active : laneRepository.findActive()) {
            if (active.getPlanId().equals(excludePlanId)) {
                continue;
            }
            List<String> otherScope = activePlanFootprints.get(active.getPlanId());
            if (otherScope == null || otherScope.isEmpty()) {
                continue;
            }
            List<String> overlaps = findOverlappingPatterns(candidateFootprint, otherScope);
            if (!overlaps.isEmpty()) {
                warnings.add("Overlap with active lane " + active.getVibeTag()
                        + " (plan " + active.getPlanId() + "): " + String.join(", ", overlaps));
            }
        }
        return warnings;
    }

    private LaneWorkspace reserveWithRetry(AllocateLaneRequest request, List<LaneServiceProfile> profiles) {
        String laneId = "lane-" + UUID.randomUUID();
        String baseSlug = (request.laneSlugSeed() == null || request.laneSlugSeed().isBlank())
                ? request.planId()
                : request.laneSlugSeed();
        for (int attempt = 0; attempt < MAX_SLOT_RESERVE_ATTEMPTS; attempt++) {
            String candidateSlug = attempt == 0 ? baseSlug : baseSlug + "-" + (attempt + 1);
            try {
                return inTx(() -> {
                    int slot = LaneSlotAllocator.findMinFreeSlot(laneRepository.findActiveSlots());
                    Map<String, Integer> ports = LaneSlotAllocator.computePorts(profiles, slot);
                    LaneWorkspace lane = LaneWorkspace.reserve(
                            new ReserveSpec(laneId, request.planId(), request.ownerUserId(),
                                    candidateSlug, slot, ports),
                            clock.instant());
                    laneRepository.save(lane);
                    return lane;
                });
            } catch (LaneSlotConflictException ex) {
                if (attempt == MAX_SLOT_RESERVE_ATTEMPTS - 1) {
                    throw new LaneConflictException("Failed to reserve unique lane slot/tag after retries: "
                            + ex.getMessage());
                }
            }
        }
        throw new LaneConflictException("Failed to reserve unique lane slot/tag");
    }

    private List<LaneServiceProfile> resolveProfiles(List<String> targetServices) {
        if (targetServices == null || targetServices.isEmpty()) {
            return List.of();
        }
        List<LaneServiceProfile> found = profileRepository.findByIds(targetServices);
        Map<String, LaneServiceProfile> byId = new LinkedHashMap<>();
        for (LaneServiceProfile profile : found) {
            if (!profile.isEnabled()) {
                throw new IllegalArgumentException("Lane service is disabled: " + profile.getServiceId());
            }
            byId.put(profile.getServiceId(), profile);
        }
        List<LaneServiceProfile> ordered = new ArrayList<>();
        for (String id : targetServices) {
            if (id == null || id.isBlank()) {
                continue;
            }
            LaneServiceProfile profile = byId.get(id.trim());
            if (profile == null) {
                throw new IllegalArgumentException("Unknown lane service: " + id);
            }
            if (!ordered.contains(profile)) {
                ordered.add(profile);
            }
        }
        return ordered;
    }

    private String validateFallbackRepo(String workspaceRoot) {
        if (workspaceRoot == null || workspaceRoot.isBlank()) {
            throw new IllegalArgumentException("Either targetServices or workspaceRoot must be provided");
        }
        return adapters.pathPolicy().requireExistingDirectory(workspaceRoot);
    }

    private List<LaneRepoTarget> buildTargets(AllocateLaneRequest request,
                                              List<LaneServiceProfile> profiles,
                                              String fallbackRepoPath,
                                              Map<String, Integer> allocatedPorts) {
        if (profiles.isEmpty()) {
            String fallbackServiceId = Path.of(fallbackRepoPath).getFileName() == null
                    ? "workspace"
                    : Path.of(fallbackRepoPath).getFileName().toString();
            String branch = (request.baseBranch() == null || request.baseBranch().isBlank())
                    ? DEFAULT_BASE_BRANCH
                    : request.baseBranch().trim();
            return List.of(new LaneRepoTarget(fallbackServiceId, fallbackRepoPath, branch, null, null));
        }
        List<LaneRepoTarget> targets = new ArrayList<>(profiles.size());
        for (LaneServiceProfile profile : profiles) {
            String realRepo = adapters.pathPolicy().requireExistingDirectory(profile.getRepoPath());
            targets.add(new LaneRepoTarget(
                    profile.getServiceId(), realRepo, profile.getBaseBranch(),
                    profile, allocatedPorts.get(profile.getServiceId())));
        }
        return targets;
    }

    private void rollbackFailedReservation(LaneWorkspace reserved, String reason) {
        try {
            inTx(() -> {
                Instant now = clock.instant();
                reserved.markFailedRollback(reason, now);
                laneRepository.update(reserved);
                return reserved;
            });
        } catch (RuntimeException ignored) {
            // Preserve the original provisioning exception for callers.
        }
    }

    private void revertIntegrating(LaneWorkspace lane, String summary) {
        inTx(() -> {
            if (lane.getStatus() == LaneStatus.INTEGRATING) {
                lane.revertToActive(summary, clock.instant());
                laneRepository.update(lane);
            }
            return lane;
        });
    }

    private LaneWorkspace requireAccessibleLane(String laneId, String actorUserId, boolean isAdmin) {
        LaneWorkspace lane = laneRepository.findById(laneId)
                .orElseThrow(() -> new LaneNotFoundException("Lane not found: " + laneId));
        if (!isAdmin && !lane.isOwnedBy(actorUserId)) {
            throw new LaneNotFoundException("Lane not found: " + laneId);
        }
        return lane;
    }

    private LaneRepoWorktree requireRepo(LaneWorkspace lane, String serviceId) {
        return lane.findRepo(serviceId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Service " + serviceId + " not found in lane " + lane.getLaneId()));
    }

    private <T> T inTx(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private List<String> findOverlappingPatterns(List<String> left, List<String> right) {
        List<String> overlaps = new ArrayList<>();
        for (String a : left) {
            String normA = normalizeFootprint(a);
            if (normA.isEmpty()) {
                continue;
            }
            for (String b : right) {
                String normB = normalizeFootprint(b);
                if (!normB.isEmpty() && patternsOverlap(normA, normB) && !overlaps.contains(a)) {
                    overlaps.add(a);
                }
            }
        }
        return overlaps;
    }

    private boolean patternsOverlap(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        String prefixA = stripGlobSuffix(a);
        String prefixB = stripGlobSuffix(b);
        return prefixA.startsWith(prefixB) || prefixB.startsWith(prefixA);
    }

    private String normalizeFootprint(String raw) {
        return raw == null ? "" : raw.trim().replace('\\', '/');
    }

    private String stripGlobSuffix(String pattern) {
        int wildcard = pattern.indexOf('*');
        return wildcard < 0 ? pattern : pattern.substring(0, wildcard);
    }
}
