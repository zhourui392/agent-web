package com.example.agentweb.infra.lane;

import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.lane.LaneServiceProfileRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SQLite JDBC repository for {@link LaneServiceProfile}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Repository
public class SqliteLaneServiceProfileRepository implements LaneServiceProfileRepository {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    private static final String COLUMNS =
            "service_id, display_name, kind, repo_path, base_branch, port_base, env_file, "
                    + "env_templates_json, shell_env_templates_json, l0_checks_json, "
                    + "l1_checks_json, l2_checks_json, shared_env_key, enabled, created_at, updated_at";

    private final JdbcTemplate jdbc;

    /**
     * Constructs the repository.
     *
     * @param jdbc Spring JDBC template bound to SQLite
     */
    public SqliteLaneServiceProfileRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(LaneServiceProfile profile) {
        jdbc.update("INSERT INTO lane_service_profile (" + COLUMNS + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                profile.getServiceId(),
                profile.getDisplayName(),
                profile.getKind(),
                profile.getRepoPath(),
                profile.getBaseBranch(),
                profile.getPortBase(),
                profile.getEnvFile(),
                writeJson(profile.getEnvTemplates()),
                writeJson(profile.getShellEnvTemplates()),
                writeJson(profile.getL0Checks()),
                writeJson(profile.getL1Checks()),
                writeJson(profile.getL2Checks()),
                profile.getSharedEnvKey(),
                profile.isEnabled() ? 1 : 0,
                profile.getCreatedAt().toEpochMilli(),
                profile.getUpdatedAt().toEpochMilli());
    }

    @Override
    public void update(LaneServiceProfile profile) {
        int rows = jdbc.update(
                "UPDATE lane_service_profile SET display_name=?, kind=?, repo_path=?, base_branch=?, "
                        + "port_base=?, env_file=?, env_templates_json=?, shell_env_templates_json=?, "
                        + "l0_checks_json=?, l1_checks_json=?, l2_checks_json=?, shared_env_key=?, "
                        + "enabled=?, updated_at=? WHERE service_id=?",
                profile.getDisplayName(),
                profile.getKind(),
                profile.getRepoPath(),
                profile.getBaseBranch(),
                profile.getPortBase(),
                profile.getEnvFile(),
                writeJson(profile.getEnvTemplates()),
                writeJson(profile.getShellEnvTemplates()),
                writeJson(profile.getL0Checks()),
                writeJson(profile.getL1Checks()),
                writeJson(profile.getL2Checks()),
                profile.getSharedEnvKey(),
                profile.isEnabled() ? 1 : 0,
                profile.getUpdatedAt().toEpochMilli(),
                profile.getServiceId());
        if (rows != 1) {
            throw new IllegalStateException("Lane service profile not found for update: " + profile.getServiceId());
        }
    }

    @Override
    public Optional<LaneServiceProfile> findById(String serviceId) {
        List<LaneServiceProfile> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM lane_service_profile WHERE service_id=?",
                this::mapRow, serviceId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<LaneServiceProfile> findAll() {
        return jdbc.query("SELECT " + COLUMNS + " FROM lane_service_profile ORDER BY service_id ASC",
                this::mapRow);
    }

    @Override
    public List<LaneServiceProfile> findByIds(Collection<String> serviceIds) {
        if (serviceIds == null || serviceIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(serviceIds.size(), "?"));
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM lane_service_profile WHERE service_id IN (" + placeholders + ")",
                this::mapRow,
                serviceIds.toArray());
    }

    @Override
    public boolean deleteById(String serviceId) {
        return jdbc.update("DELETE FROM lane_service_profile WHERE service_id=?", serviceId) > 0;
    }

    private LaneServiceProfile mapRow(ResultSet rs, int rowNum) throws SQLException {
        int rawPort = rs.getInt("port_base");
        Integer portBase = rs.wasNull() ? null : rawPort;
        return LaneServiceProfile.builder()
                .serviceId(rs.getString("service_id"))
                .displayName(rs.getString("display_name"))
                .kind(rs.getString("kind"))
                .repoPath(rs.getString("repo_path"))
                .baseBranch(rs.getString("base_branch"))
                .portBase(portBase)
                .envFile(rs.getString("env_file"))
                .envTemplates(readMap(rs.getString("env_templates_json")))
                .shellEnvTemplates(readMap(rs.getString("shell_env_templates_json")))
                .l0Checks(readList(rs.getString("l0_checks_json")))
                .l1Checks(readList(rs.getString("l1_checks_json")))
                .l2Checks(readList(rs.getString("l2_checks_json")))
                .sharedEnvKey(rs.getString("shared_env_key"))
                .enabled(rs.getInt("enabled") == 1)
                .createdAt(Instant.ofEpochMilli(rs.getLong("created_at")))
                .updatedAt(Instant.ofEpochMilli(rs.getLong("updated_at")))
                .build();
    }

    private static String writeJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize lane service profile field", ex);
        }
    }

    private static Map<String, String> readMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> map = MAPPER.readValue(json, STRING_MAP_TYPE);
            return map == null ? Map.of() : map;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize lane service env templates", ex);
        }
    }

    private static List<String> readList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> list = MAPPER.readValue(json, STRING_LIST_TYPE);
            return list == null ? List.of() : list;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize lane service checks", ex);
        }
    }
}
