package com.example.agentweb.infra.lane;

import com.example.agentweb.domain.lane.LaneRepoWorktree;
import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.lane.LaneSlotConflictException;
import com.example.agentweb.domain.lane.LaneStatus;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.domain.lane.LaneWorkspace.ReserveSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real SQLite tests for {@link SqliteLaneServiceProfileRepository} and {@link SqliteLaneWorkspaceRepository}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class SqliteLaneRepositoriesTest {

    private static final Instant T0 = Instant.parse("2026-12-20T01:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-20T01:05:00Z");

    @TempDir
    Path tempDir;

    private SqliteLaneServiceProfileRepository profileRepository;
    private SqliteLaneWorkspaceRepository laneRepository;

    @BeforeEach
    void setUp() {
        SingleConnectionDataSource ds = new SingleConnectionDataSource(
                "jdbc:sqlite:" + tempDir.resolve("lane.db"), true);
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("PRAGMA foreign_keys = ON");
        jdbc.execute("CREATE TABLE lane_service_profile ("
                + "service_id TEXT PRIMARY KEY, display_name TEXT NOT NULL, "
                + "kind TEXT NOT NULL DEFAULT 'generic', repo_path TEXT NOT NULL, "
                + "base_branch TEXT NOT NULL, port_base INTEGER, env_file TEXT, "
                + "env_templates_json TEXT NOT NULL DEFAULT '{}', "
                + "shell_env_templates_json TEXT NOT NULL DEFAULT '{}', "
                + "l0_checks_json TEXT NOT NULL DEFAULT '[]', "
                + "l1_checks_json TEXT NOT NULL DEFAULT '[]', "
                + "l2_checks_json TEXT NOT NULL DEFAULT '[]', "
                + "shared_env_key TEXT, enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)), "
                + "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)");
        jdbc.execute("CREATE TABLE lane_workspace ("
                + "lane_id TEXT PRIMARY KEY, plan_id TEXT NOT NULL, owner_user_id TEXT NOT NULL, "
                + "lane_slug TEXT NOT NULL, slot INTEGER NOT NULL CHECK (slot >= 1), "
                + "vibe_tag TEXT NOT NULL, status TEXT NOT NULL CHECK (status IN ("
                + "'PROVISIONING','ACTIVE','INTEGRATING','RELEASING','RELEASED','FAILED_ROLLBACK')), "
                + "allocated_ports_json TEXT NOT NULL DEFAULT '{}', error_message TEXT, "
                + "version INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0), "
                + "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, released_at INTEGER)");
        jdbc.execute("CREATE UNIQUE INDEX uk_lane_active_slot ON lane_workspace(slot) "
                + "WHERE status IN ('PROVISIONING','ACTIVE','INTEGRATING','RELEASING')");
        jdbc.execute("CREATE UNIQUE INDEX uk_lane_active_tag ON lane_workspace(vibe_tag) "
                + "WHERE status IN ('PROVISIONING','ACTIVE','INTEGRATING','RELEASING')");
        jdbc.execute("CREATE UNIQUE INDEX uk_lane_active_plan ON lane_workspace(plan_id) "
                + "WHERE status IN ('PROVISIONING','ACTIVE','INTEGRATING','RELEASING')");
        jdbc.execute("CREATE TABLE lane_repo_worktree ("
                + "id TEXT PRIMARY KEY, lane_id TEXT NOT NULL, service_id TEXT NOT NULL, "
                + "repo_path TEXT NOT NULL, base_ref TEXT NOT NULL, base_commit TEXT NOT NULL, "
                + "branch_name TEXT NOT NULL, worktree_path TEXT NOT NULL, allocated_port INTEGER, "
                + "env_file_written TEXT, env_keys_json TEXT NOT NULL DEFAULT '[]', "
                + "created_at INTEGER NOT NULL, UNIQUE (lane_id, service_id), "
                + "FOREIGN KEY (lane_id) REFERENCES lane_workspace(lane_id) ON DELETE CASCADE)");

        profileRepository = new SqliteLaneServiceProfileRepository(jdbc);
        laneRepository = new SqliteLaneWorkspaceRepository(jdbc);
    }

    @Test
    void profileCrudRoundTripsAllFields() {
        LaneServiceProfile profile = LaneServiceProfile.builder()
                .serviceId("vv-dine-order-service")
                .displayName("Order Service")
                .kind("java")
                .repoPath("/ws/order")
                .baseBranch("master")
                .portBase(9192)
                .envFile(".env.local")
                .envTemplates(Map.of("TAG", "{tag}"))
                .shellEnvTemplates(Map.of("PORT", "{port}"))
                .l0Checks(List.of("mvn test -q"))
                .l1Checks(List.of("curl localhost:{port}/health"))
                .l2Checks(List.of("npm run e2e"))
                .sharedEnvKey("bj-vv-test")
                .enabled(true)
                .createdAt(T0)
                .updatedAt(T0)
                .build();
        profileRepository.save(profile);

        LaneServiceProfile loaded = profileRepository.findById("vv-dine-order-service").orElseThrow();
        assertEquals(9192, loaded.getPortBase());
        assertEquals("bj-vv-test", loaded.getSharedEnvKey());
        assertEquals(List.of("mvn test -q"), loaded.getL0Checks());
        assertEquals(1, profileRepository.findByIds(List.of("vv-dine-order-service")).size());

        LaneServiceProfile updated = LaneServiceProfile.builder()
                .serviceId("vv-dine-order-service").displayName("Order v2").kind("java")
                .repoPath("/ws/order").baseBranch("main").portBase(9192).enabled(false)
                .createdAt(T0).updatedAt(T1).build();
        profileRepository.update(updated);
        assertEquals("Order v2", profileRepository.findById("vv-dine-order-service").orElseThrow().getDisplayName());
        assertTrue(profileRepository.deleteById("vv-dine-order-service"));
        assertTrue(profileRepository.findAll().isEmpty());
    }

    @Test
    void enforcesActiveSlotUniquenessAndReusesSlotAfterRelease() {
        LaneWorkspace lane1 = LaneWorkspace.reserve(
                new ReserveSpec("lane-1", "plan-1", "u1", "slug-a", 1, Map.of("svc-a", 9202)), T0);
        laneRepository.save(lane1);

        LaneWorkspace duplicateSlot = LaneWorkspace.reserve(
                new ReserveSpec("lane-2", "plan-2", "u1", "slug-b", 1, Map.of()), T0);
        assertThrows(LaneSlotConflictException.class, () -> laneRepository.save(duplicateSlot));

        LaneWorkspace duplicateTag = LaneWorkspace.reserve(
                new ReserveSpec("lane-3", "plan-3", "u1", "slug-a", 2, Map.of()), T0);
        assertThrows(LaneSlotConflictException.class, () -> laneRepository.save(duplicateTag));

        LaneRepoWorktree repo = LaneRepoWorktree.builder()
                .id("lwt-1").laneId("lane-1").serviceId("svc-a").repoPath("/ws/a")
                .baseRef("master").baseCommit("deadbeef").branchName("feature/slug-a")
                .worktreePath("/lanes/slug-a/svc-a").allocatedPort(9202)
                .envFileWritten("/lanes/slug-a/svc-a/.env.local").envKeys(List.of("TAG")).createdAt(T0).build();
        lane1.activate(List.of(repo), Map.of("svc-a", 9202), T1);
        laneRepository.update(lane1);

        LaneWorkspace loaded = laneRepository.findActiveByPlanId("plan-1").orElseThrow();
        assertEquals(LaneStatus.ACTIVE, loaded.getStatus());
        assertEquals(1, loaded.getRepos().size());
        assertEquals(List.of("TAG"), loaded.getRepos().get(0).getEnvKeys());
        assertEquals(List.of(1), laneRepository.findActiveSlots());

        loaded.markReleasing(T1);
        loaded.markReleased(T1);
        laneRepository.update(loaded);
        assertTrue(laneRepository.findActiveSlots().isEmpty());

        // Slot 1 and vibe-tag vv-slug-a are now reusable.
        LaneWorkspace reused = LaneWorkspace.reserve(
                new ReserveSpec("lane-4", "plan-4", "u2", "slug-a", 1, Map.of()), T1);
        laneRepository.save(reused);
        assertEquals(List.of(1), laneRepository.findActiveSlots());
    }
}
