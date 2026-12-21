package com.example.agentweb.app.lane;

import com.example.agentweb.app.lane.LaneModels.AllocateLaneRequest;
import com.example.agentweb.app.lane.LaneModels.LaneServiceImportCommand;
import com.example.agentweb.app.lane.LaneModels.LaneServiceImportResult;
import com.example.agentweb.app.lane.LaneModels.LaneServiceUpsertCommand;
import com.example.agentweb.app.lane.port.LaneEnvRenderer;
import com.example.agentweb.app.lane.port.LanePortProbe;
import com.example.agentweb.app.lane.port.LaneServicesJsonParser;
import com.example.agentweb.app.lane.port.LaneServicesJsonParser.ImportedServiceEntry;
import com.example.agentweb.app.lane.port.LaneServicesJsonParser.ParsedServicesImport;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway;
import com.example.agentweb.domain.lane.LaneConflictException;
import com.example.agentweb.domain.lane.LaneForbiddenException;
import com.example.agentweb.domain.lane.LaneNotFoundException;
import com.example.agentweb.domain.lane.LanePortUnavailableException;
import com.example.agentweb.domain.lane.LaneRepoWorktree;
import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.lane.LaneServiceProfileRepository;
import com.example.agentweb.domain.lane.LaneStatus;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.domain.lane.LaneWorkspaceRepository;
import com.example.agentweb.domain.worktree.WorkspacePathPolicy;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Application-layer tests for {@link LaneProvisionerService} and {@link LaneServiceRegistryAppService}
 * covering T3, T4-err, T5, and owner/ADMIN release isolation.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class LaneProvisionerAndRegistryTest {

    private static final Instant NOW = Instant.parse("2026-12-20T02:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void t3AllocatesMinFreeSlotsAndReusesReleasedSlot() {
        InMemoryLaneRepo laneRepo = new InMemoryLaneRepo();
        LaneServiceProfileRepository profileRepo = mock(LaneServiceProfileRepository.class);
        LanePortProbe probe = mock(LanePortProbe.class);
        LaneEnvRenderer envRenderer = mock(LaneEnvRenderer.class);
        LaneWorktreeGateway gateway = mock(LaneWorktreeGateway.class);
        WorkspacePathPolicy policy = mock(WorkspacePathPolicy.class);

        when(policy.requireExistingDirectory("/ws/repo")).thenReturn("/ws/repo");
        when(gateway.provisionLaneWorktrees(any())).thenAnswer(inv -> {
            LaneWorktreeGateway.ProvisionLaneWorktreesCommand cmd = inv.getArgument(0);
            return List.of(LaneRepoWorktree.builder()
                    .id("lwt-" + cmd.lane().getSlot()).laneId(cmd.lane().getLaneId())
                    .serviceId("repo").repoPath("/ws/repo").baseRef("master")
                    .baseCommit("abc").branchName(cmd.lane().branchName())
                    .worktreePath("/lanes/" + cmd.lane().getLaneSlug() + "/repo").createdAt(NOW).build());
        });
        when(gateway.releaseLaneWorktrees(any(), anyBoolean())).thenReturn(List.of());

        LaneProvisionerService service = new LaneProvisionerService(
                laneRepo, profileRepo, new LaneRuntimeAdapters(probe, envRenderer, gateway, policy), null, CLOCK);

        LaneWorkspace l1 = service.allocateLane(
                new AllocateLaneRequest("p1", "u1", "slug-1", List.of(), "/ws/repo", "master"));
        LaneWorkspace l2 = service.allocateLane(
                new AllocateLaneRequest("p2", "u1", "slug-2", List.of(), "/ws/repo", "master"));
        LaneWorkspace l3 = service.allocateLane(
                new AllocateLaneRequest("p3", "u1", "slug-3", List.of(), "/ws/repo", "master"));
        assertEquals(1, l1.getSlot());
        assertEquals(2, l2.getSlot());
        assertEquals(3, l3.getSlot());

        service.releaseLane(l2.getLaneId(), "u1", false, false);
        LaneWorkspace l4 = service.allocateLane(
                new AllocateLaneRequest("p4", "u1", "slug-4", List.of(), "/ws/repo", "master"));
        assertEquals(2, l4.getSlot());

        assertThrows(LaneNotFoundException.class,
                () -> service.releaseLane(l1.getLaneId(), "other-user", false, false));
        assertThrows(LaneForbiddenException.class,
                () -> service.releaseLane(l1.getLaneId(), "u1", false, true));
        LaneWorkspace adminForced = service.releaseLane(l1.getLaneId(), "admin", true, true);
        assertEquals(LaneStatus.RELEASED, adminForced.getStatus());
    }

    @Test
    void t4ErrPortConflictMarksFailedRollbackAndFreesSlot() {
        InMemoryLaneRepo laneRepo = new InMemoryLaneRepo();
        LaneServiceProfileRepository profileRepo = mock(LaneServiceProfileRepository.class);
        LanePortProbe probe = mock(LanePortProbe.class);
        LaneEnvRenderer envRenderer = mock(LaneEnvRenderer.class);
        LaneWorktreeGateway gateway = mock(LaneWorktreeGateway.class);
        WorkspacePathPolicy policy = mock(WorkspacePathPolicy.class);

        LaneServiceProfile svc = LaneServiceProfile.builder()
                .serviceId("svc-a").displayName("Svc A").kind("java")
                .repoPath("/ws/svc-a").baseBranch("master").portBase(9192)
                .createdAt(NOW).updatedAt(NOW).build();
        when(profileRepo.findByIds(List.of("svc-a"))).thenReturn(List.of(svc));
        when(policy.requireExistingDirectory("/ws/svc-a")).thenReturn("/ws/svc-a");
        doThrow(new LanePortUnavailableException("svc-a", 9202, new RuntimeException("bind")))
                .when(probe).requirePortsAvailable(anyMap());

        LaneProvisionerService service = new LaneProvisionerService(
                laneRepo, profileRepo, new LaneRuntimeAdapters(probe, envRenderer, gateway, policy), null, CLOCK);

        assertThrows(LanePortUnavailableException.class, () -> service.allocateLane(
                new AllocateLaneRequest("p1", "u1", "busy-port", List.of("svc-a"), null, null)));
        assertTrue(laneRepo.findActiveSlots().isEmpty());
        LaneWorkspace stored = laneRepo.store.values().iterator().next();
        assertEquals(LaneStatus.FAILED_ROLLBACK, stored.getStatus());
        assertTrue(stored.getErrorMessage().contains("9202"));
    }

    @Test
    void detectsCrossLaneFileFootprintConflicts() {
        InMemoryLaneRepo laneRepo = new InMemoryLaneRepo();
        LaneWorkspace active = LaneWorkspace.reserve(
                new LaneWorkspace.ReserveSpec("l1", "plan-active", "u1", "active", 1, Map.of()), NOW);
        active.activate(List.of(), Map.of(), NOW);
        laneRepo.save(active);

        LaneProvisionerService service = new LaneProvisionerService(
                laneRepo, mock(LaneServiceProfileRepository.class),
                new LaneRuntimeAdapters(mock(LanePortProbe.class), mock(LaneEnvRenderer.class),
                        mock(LaneWorktreeGateway.class), mock(WorkspacePathPolicy.class)),
                null, CLOCK);

        List<String> warnings = service.detectFileFootprintConflicts(
                "plan-new",
                List.of("src/main/java/com/example/OrderService.java"),
                Map.of("plan-active", List.of("src/main/java/com/example/**")));
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("vv-active"));
    }

    @Test
    void t5RegistryValidatesPathsImportsAndBlocksActiveServiceDelete() {
        LaneServiceProfileRepository profileRepo = mock(LaneServiceProfileRepository.class);
        InMemoryLaneRepo laneRepo = new InMemoryLaneRepo();
        LaneServicesJsonParser parser = mock(LaneServicesJsonParser.class);
        WorkspacePathPolicy policy = mock(WorkspacePathPolicy.class);

        when(policy.requireExistingDirectory("/bad/path"))
                .thenThrow(new IllegalArgumentException("Path out of allowed roots"));
        when(policy.requireExistingDirectory("/ws/svc-a")).thenReturn("/ws/svc-a");
        when(profileRepo.findById("svc-a")).thenReturn(Optional.empty());

        LaneServiceRegistryAppService registry = new LaneServiceRegistryAppService(
                profileRepo, laneRepo, parser, policy, CLOCK);

        assertThrows(IllegalArgumentException.class, () -> registry.create(new LaneServiceUpsertCommand(
                "svc-bad", "Bad", "java", "/bad/path", "master", 9000,
                null, Map.of(), Map.of(), List.of(), List.of(), List.of(), null, true)));

        when(parser.parse(eq(null), any())).thenReturn(new ParsedServicesImport(List.of(
                new ImportedServiceEntry("svc-a", "Svc A", "java", "/ws/svc-a", true, "master", 9192,
                        null, Map.of(), Map.of("VV_TAG", "{tag}"), List.of("mvn test"), List.of(), List.of(), null),
                new ImportedServiceEntry("svc-remote", "Remote", "java", "", false, "master", null,
                        null, Map.of(), Map.of(), List.of(), List.of(), List.of(), null)
        ), List.of()));
        when(profileRepo.findAll()).thenReturn(List.of());

        LaneServiceImportResult imported = registry.importServices(new LaneServiceImportCommand(null, "{}"));
        assertEquals(1, imported.imported());
        assertEquals(1, imported.warnings().size());

        LaneWorkspace activeLane = LaneWorkspace.reserve(
                new LaneWorkspace.ReserveSpec("l1", "p1", "u1", "s1", 1, Map.of("svc-a", 9202)), NOW);
        activeLane.activate(List.of(), Map.of("svc-a", 9202), NOW);
        laneRepo.save(activeLane);
        when(profileRepo.findById("svc-a")).thenReturn(Optional.of(LaneServiceProfile.builder()
                .serviceId("svc-a").displayName("Svc A").repoPath("/ws/svc-a").baseBranch("master")
                .createdAt(NOW).updatedAt(NOW).build()));
        assertThrows(LaneConflictException.class, () -> registry.delete("svc-a"));
    }

    /**
     * Minimal in-memory lane repository for pure app-layer unit tests.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    private static final class InMemoryLaneRepo implements LaneWorkspaceRepository {

        private final Map<String, LaneWorkspace> store = new ConcurrentHashMap<>();

        @Override
        public void save(LaneWorkspace lane) {
            store.put(lane.getLaneId(), lane);
        }

        @Override
        public void update(LaneWorkspace lane) {
            store.put(lane.getLaneId(), lane);
            lane.markPersisted();
        }

        @Override
        public Optional<LaneWorkspace> findById(String laneId) {
            return Optional.ofNullable(store.get(laneId));
        }

        @Override
        public Optional<LaneWorkspace> findActiveByPlanId(String planId) {
            return store.values().stream()
                    .filter(l -> l.getPlanId().equals(planId) && l.getStatus().isActive())
                    .findFirst();
        }

        @Override
        public List<LaneWorkspace> findActive() {
            return new ArrayList<>(store.values().stream()
                    .filter(l -> l.getStatus().isActive())
                    .toList());
        }

        @Override
        public List<Integer> findActiveSlots() {
            return store.values().stream()
                    .filter(l -> l.getStatus().isActive())
                    .map(LaneWorkspace::getSlot)
                    .toList();
        }
    }
}
