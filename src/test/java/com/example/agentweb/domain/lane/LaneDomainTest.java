package com.example.agentweb.domain.lane;

import com.example.agentweb.domain.lane.LaneWorkspace.ReserveSpec;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure domain tests for {@link LaneWorkspace}, {@link LaneServiceProfile}, and {@link LaneSlotAllocator}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class LaneDomainTest {

    private static final Instant T0 = Instant.parse("2026-12-20T01:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-20T01:05:00Z");

    @Test
    void slotAllocatorFindsMinFreeSlotAndReusesReleasedSlot() {
        assertEquals(1, LaneSlotAllocator.findMinFreeSlot(List.of()));
        assertEquals(4, LaneSlotAllocator.findMinFreeSlot(List.of(1, 2, 3)));
        assertEquals(2, LaneSlotAllocator.findMinFreeSlot(List.of(1, 3)));
        assertEquals(1, LaneSlotAllocator.findMinFreeSlot(List.of(2, 3)));
    }

    @Test
    void detectsPortBaseModuloCollisionsAndMissingPortRefs() {
        LaneServiceProfile order = profile("vv-dine-order-service", 9192, Map.of(), Map.of());
        LaneServiceProfile dupMod = profile("vv-other-service", 8202, Map.of(), Map.of());
        LaneServiceProfile web = profile("vv-dine-order-web", null,
                Map.of(
                        "VITE_ORDER_URL", "http://127.0.0.1:{port:vv-dine-order-service}",
                        "VITE_MISSING_URL", "http://127.0.0.1:{port:vv-missing-svc}"),
                Map.of());

        List<String> collisions = LaneSlotAllocator.detectPortBaseModuloCollisions(List.of(order, dupMod, web));
        assertEquals(1, collisions.size());
        assertTrue(collisions.get(0).contains("vv-dine-order-service"));
        assertTrue(collisions.get(0).contains("vv-other-service"));

        List<String> missingRefs = LaneSlotAllocator.detectMissingPortReferences(List.of(order, web));
        assertEquals(1, missingRefs.size());
        assertTrue(missingRefs.get(0).contains("vv-missing-svc"));
    }

    @Test
    void laneWorkspaceEnforcesLifecycleTransitionsAndPortFormula() {
        assertEquals(9202, LaneWorkspace.computePort(9192, 1));
        assertEquals(9212, LaneWorkspace.computePort(9192, 2));
        assertEquals("vv-feat-order", LaneWorkspace.buildVibeTag("Feat_Order!!"));
        assertEquals("feature/feat-order", LaneWorkspace.buildBranchName("Feat_Order!!"));

        LaneWorkspace lane = LaneWorkspace.reserve(
                new ReserveSpec("lane-1", "plan-1", "u1", "Order_Sync!", 1, Map.of("svc-a", 9202)), T0);
        assertEquals(LaneStatus.PROVISIONING, lane.getStatus());
        assertEquals("vv-order-sync", lane.getVibeTag());
        assertEquals("feature/order-sync", lane.branchName());
        assertThrows(IllegalStateException.class, lane::requireActive);
        assertThrows(IllegalStateException.class, () -> lane.markReleased(T1));

        LaneRepoWorktree repo = LaneRepoWorktree.builder()
                .id("lwt-1").laneId("lane-1").serviceId("svc-a").repoPath("/tmp/repo")
                .baseRef("master").baseCommit("abc123").branchName("feature/order-sync")
                .worktreePath("/tmp/lanes/order-sync/svc-a").allocatedPort(9202).createdAt(T0).build();
        lane.activate(List.of(repo), Map.of("svc-a", 9202), T1);
        assertEquals(LaneStatus.ACTIVE, lane.getStatus());
        assertEquals(1L, lane.getVersion());
        lane.requireActive();
        assertTrue(lane.referencesService("svc-a"));
        assertFalse(lane.referencesService("svc-z"));

        lane.markIntegrating(T1);
        assertEquals(LaneStatus.INTEGRATING, lane.getStatus());
        lane.revertToActive("conflict", T1);
        assertEquals(LaneStatus.ACTIVE, lane.getStatus());
        assertEquals("conflict", lane.getErrorMessage());

        lane.markReleasing(T1);
        lane.markReleased(T1);
        assertEquals(LaneStatus.RELEASED, lane.getStatus());
        assertTrue(lane.getStatus().isTerminal());
        assertFalse(lane.getStatus().isActive());
        assertThrows(IllegalStateException.class, () -> lane.markIntegrating(T1));
    }

    @Test
    void profileValidationRejectsUnsafeValues() {
        assertThrows(IllegalArgumentException.class, () -> LaneServiceProfile.builder()
                .serviceId("bad id!").displayName("Bad").repoPath("/tmp/repo")
                .createdAt(T0).updatedAt(T0).build());
        assertThrows(IllegalArgumentException.class, () -> LaneServiceProfile.builder()
                .serviceId("svc").displayName("Svc").repoPath("relative/path")
                .createdAt(T0).updatedAt(T0).build());
        assertThrows(IllegalArgumentException.class, () -> LaneServiceProfile.builder()
                .serviceId("svc").displayName("Svc").repoPath("/tmp/repo").envFile("../escape.env")
                .createdAt(T0).updatedAt(T0).build());
        assertThrows(IllegalArgumentException.class, () -> LaneServiceProfile.builder()
                .serviceId("svc").displayName("Svc").repoPath("/tmp/repo").portBase(70000)
                .createdAt(T0).updatedAt(T0).build());

        LaneServiceProfile noPort = profile("lib", null, Map.of(), Map.of());
        assertNull(noPort.computePort(2));
        assertEquals("generic", LaneServiceProfile.normalizeKind("prototype"));
    }

    private LaneServiceProfile profile(String id,
                                       Integer portBase,
                                       Map<String, String> envTemplates,
                                       Map<String, String> shellEnv) {
        return LaneServiceProfile.builder()
                .serviceId(id)
                .displayName(id)
                .kind("java")
                .repoPath("/tmp/" + id)
                .baseBranch("master")
                .portBase(portBase)
                .envTemplates(envTemplates)
                .shellEnvTemplates(shellEnv)
                .createdAt(T0)
                .updatedAt(T0)
                .build();
    }
}
