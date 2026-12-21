package com.example.agentweb.infra.lane;

import com.example.agentweb.domain.lane.LaneRepoWorktree;
import com.example.agentweb.domain.lane.LaneSlotConflictException;
import com.example.agentweb.domain.lane.LaneStatus;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.domain.lane.LaneWorkspaceRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SQLite JDBC repository for {@link LaneWorkspace} aggregates and {@code lane_repo_worktree} rows.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Repository
public class SqliteLaneWorkspaceRepository implements LaneWorkspaceRepository {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Integer>> PORTS_MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    private static final String ACTIVE_STATUSES_SQL =
            "('PROVISIONING', 'ACTIVE', 'INTEGRATING', 'RELEASING')";
    private static final String LANE_COLUMNS =
            "lane_id, plan_id, owner_user_id, lane_slug, slot, vibe_tag, status, "
                    + "allocated_ports_json, error_message, version, created_at, updated_at, released_at";
    private static final String REPO_COLUMNS =
            "id, lane_id, service_id, repo_path, base_ref, base_commit, branch_name, "
                    + "worktree_path, allocated_port, env_file_written, env_keys_json, created_at";

    private final JdbcTemplate jdbc;

    /**
     * Constructs the repository.
     *
     * @param jdbc Spring JDBC template bound to SQLite
     */
    public SqliteLaneWorkspaceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(LaneWorkspace lane) {
        try {
            jdbc.update("INSERT INTO lane_workspace (" + LANE_COLUMNS + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    lane.getLaneId(),
                    lane.getPlanId(),
                    lane.getOwnerUserId(),
                    lane.getLaneSlug(),
                    lane.getSlot(),
                    lane.getVibeTag(),
                    lane.getStatus().name(),
                    writeJson(lane.getAllocatedPorts()),
                    lane.getErrorMessage(),
                    lane.getVersion(),
                    lane.getCreatedAt().toEpochMilli(),
                    lane.getUpdatedAt().toEpochMilli(),
                    millis(lane.getReleasedAt()));
            replaceRepos(lane.getLaneId(), lane.getRepos());
        } catch (DataAccessException ex) {
            if (isSlotTagOrPlanConflict(ex)) {
                throw new LaneSlotConflictException(
                        "Active lane unique constraint conflict for slot=" + lane.getSlot()
                                + ", tag=" + lane.getVibeTag() + ", plan=" + lane.getPlanId(), ex);
            }
            throw ex;
        }
    }

    @Override
    public void update(LaneWorkspace lane) {
        long expectedVersion = lane.getLoadedVersion();
        int rows = jdbc.update(
                "UPDATE lane_workspace SET status=?, allocated_ports_json=?, error_message=?, "
                        + "version=?, updated_at=?, released_at=? WHERE lane_id=? AND version=?",
                lane.getStatus().name(),
                writeJson(lane.getAllocatedPorts()),
                lane.getErrorMessage(),
                lane.getVersion(),
                lane.getUpdatedAt().toEpochMilli(),
                millis(lane.getReleasedAt()),
                lane.getLaneId(),
                expectedVersion);
        if (rows != 1) {
            throw new IllegalStateException("Stale lane_workspace version: " + lane.getLaneId());
        }
        if (!lane.getRepos().isEmpty()) {
            replaceRepos(lane.getLaneId(), lane.getRepos());
        }
        lane.markPersisted();
    }

    @Override
    public Optional<LaneWorkspace> findById(String laneId) {
        List<LaneWorkspace> rows = jdbc.query(
                "SELECT " + LANE_COLUMNS + " FROM lane_workspace WHERE lane_id=?",
                this::mapLaneRow, laneId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public Optional<LaneWorkspace> findActiveByPlanId(String planId) {
        List<LaneWorkspace> rows = jdbc.query(
                "SELECT " + LANE_COLUMNS + " FROM lane_workspace WHERE plan_id=? AND status IN "
                        + ACTIVE_STATUSES_SQL,
                this::mapLaneRow, planId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<LaneWorkspace> findActive() {
        return jdbc.query(
                "SELECT " + LANE_COLUMNS + " FROM lane_workspace WHERE status IN "
                        + ACTIVE_STATUSES_SQL + " ORDER BY slot ASC",
                this::mapLaneRow);
    }

    @Override
    public List<Integer> findActiveSlots() {
        return jdbc.query(
                "SELECT slot FROM lane_workspace WHERE status IN " + ACTIVE_STATUSES_SQL + " ORDER BY slot ASC",
                (rs, rowNum) -> rs.getInt("slot"));
    }

    private void replaceRepos(String laneId, List<LaneRepoWorktree> repos) {
        jdbc.update("DELETE FROM lane_repo_worktree WHERE lane_id=?", laneId);
        if (repos == null || repos.isEmpty()) {
            return;
        }
        for (LaneRepoWorktree repo : repos) {
            jdbc.update("INSERT INTO lane_repo_worktree (" + REPO_COLUMNS + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                    repo.getId(),
                    laneId,
                    repo.getServiceId(),
                    repo.getRepoPath(),
                    repo.getBaseRef(),
                    repo.getBaseCommit(),
                    repo.getBranchName(),
                    repo.getWorktreePath(),
                    repo.getAllocatedPort(),
                    repo.getEnvFileWritten(),
                    writeJson(repo.getEnvKeys()),
                    repo.getCreatedAt().toEpochMilli());
        }
    }

    private List<LaneRepoWorktree> findRepos(String laneId) {
        return jdbc.query(
                "SELECT " + REPO_COLUMNS + " FROM lane_repo_worktree WHERE lane_id=? ORDER BY service_id ASC",
                this::mapRepoRow, laneId);
    }

    private LaneWorkspace mapLaneRow(ResultSet rs, int rowNum) throws SQLException {
        String laneId = rs.getString("lane_id");
        long releasedMillis = rs.getLong("released_at");
        Instant releasedAt = rs.wasNull() ? null : Instant.ofEpochMilli(releasedMillis);
        return LaneWorkspace.builder()
                .laneId(laneId)
                .planId(rs.getString("plan_id"))
                .ownerUserId(rs.getString("owner_user_id"))
                .laneSlug(rs.getString("lane_slug"))
                .slot(rs.getInt("slot"))
                .vibeTag(rs.getString("vibe_tag"))
                .status(LaneStatus.valueOf(rs.getString("status")))
                .allocatedPorts(readPortsMap(rs.getString("allocated_ports_json")))
                .repos(findRepos(laneId))
                .errorMessage(rs.getString("error_message"))
                .version(rs.getLong("version"))
                .createdAt(Instant.ofEpochMilli(rs.getLong("created_at")))
                .updatedAt(Instant.ofEpochMilli(rs.getLong("updated_at")))
                .releasedAt(releasedAt)
                .build();
    }

    private LaneRepoWorktree mapRepoRow(ResultSet rs, int rowNum) throws SQLException {
        int rawPort = rs.getInt("allocated_port");
        Integer port = rs.wasNull() ? null : rawPort;
        return LaneRepoWorktree.builder()
                .id(rs.getString("id"))
                .laneId(rs.getString("lane_id"))
                .serviceId(rs.getString("service_id"))
                .repoPath(rs.getString("repo_path"))
                .baseRef(rs.getString("base_ref"))
                .baseCommit(rs.getString("base_commit"))
                .branchName(rs.getString("branch_name"))
                .worktreePath(rs.getString("worktree_path"))
                .allocatedPort(port)
                .envFileWritten(rs.getString("env_file_written"))
                .envKeys(readStringList(rs.getString("env_keys_json")))
                .createdAt(Instant.ofEpochMilli(rs.getLong("created_at")))
                .build();
    }

    private static boolean isSlotTagOrPlanConflict(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            String msg = cursor.getMessage();
            if (msg != null && (msg.contains("UNIQUE constraint failed")
                    || msg.contains("SQLITE_CONSTRAINT_UNIQUE")
                    || msg.contains("uk_lane_active_slot")
                    || msg.contains("uk_lane_active_tag")
                    || msg.contains("uk_lane_active_plan"))) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private static Long millis(Instant instant) {
        return instant == null ? null : instant.toEpochMilli();
    }

    private static String writeJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize lane workspace field", ex);
        }
    }

    private static Map<String, Integer> readPortsMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Integer> map = MAPPER.readValue(json, PORTS_MAP_TYPE);
            return map == null ? Map.of() : map;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize lane allocated ports", ex);
        }
    }

    private static List<String> readStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> list = MAPPER.readValue(json, STRING_LIST_TYPE);
            return list == null ? List.of() : list;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize lane repo env keys", ex);
        }
    }
}
