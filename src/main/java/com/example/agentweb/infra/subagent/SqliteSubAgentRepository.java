package com.example.agentweb.infra.subagent;

import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentRepository;
import com.example.agentweb.domain.subagent.SubAgentRevision;
import com.example.agentweb.domain.subagent.SubAgentUnavailableException;
import com.example.agentweb.domain.subagent.SubAgentVersionConflictException;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 子 agent 定义、不可变版本和授权的 SQLite 仓储。
 *
 * @author alex
 * @since 2026-11-07
 */
@Repository
public class SqliteSubAgentRepository implements SubAgentRepository {

    private final JdbcTemplate jdbc;
    private final SubAgentSnapshotCodec codec;

    public SqliteSubAgentRepository(JdbcTemplate jdbc, SubAgentSnapshotCodec codec) {
        this.jdbc = jdbc;
        this.codec = codec;
    }

    @Override
    public Optional<SubAgentDefinition> findById(String id) {
        List<DefinitionRow> rows = jdbc.query(
                "SELECT id, published_revision, enabled, draft_json, created_at, updated_at, version "
                        + "FROM sub_agent_definition WHERE id=?",
                this::mapRow, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(restore(rows.get(0)));
    }

    @Override
    public Optional<SubAgentDefinition> findByMentionName(String mentionName) {
        List<String> ids = jdbc.queryForList(
                "SELECT id FROM sub_agent_definition WHERE mention_name=?",
                String.class, mentionName);
        return ids.isEmpty() ? Optional.empty() : findById(ids.get(0));
    }

    @Override
    public List<SubAgentDefinition> findAll() {
        List<String> ids = jdbc.queryForList(
                "SELECT id FROM sub_agent_definition ORDER BY created_at, id", String.class);
        List<SubAgentDefinition> result = new ArrayList<SubAgentDefinition>();
        for (String id : ids) {
            findById(id).ifPresent(result::add);
        }
        return result;
    }

    @Override
    public void save(SubAgentDefinition definition) {
        if (definition.getVersion() == 0L) {
            jdbc.update("INSERT INTO sub_agent_definition "
                            + "(id, mention_name, display_name, description, enabled, draft_json, "
                            + "published_revision, version, created_at, updated_at) "
                            + "VALUES (?,?,?,?,?,?,?,?,?,?)",
                    definition.getId(), definition.getDraft().getMentionName(),
                    definition.getDraft().getDisplayName(), definition.getDraft().getDescription(),
                    definition.isEnabled() ? 1 : 0, codec.writeConfig(definition.getDraft()),
                    definition.getPublishedRevision() == null ? null
                            : definition.getPublishedRevision().getRevision(),
                    definition.getVersion(), definition.getCreatedAt().toEpochMilli(),
                    definition.getUpdatedAt().toEpochMilli());
        } else {
            long expectedVersion = definition.getVersion() - 1L;
            int rows = jdbc.update("UPDATE sub_agent_definition SET mention_name=?, "
                            + "display_name=?, description=?, enabled=?, draft_json=?, "
                            + "published_revision=?, version=?, updated_at=? "
                            + "WHERE id=? AND version=?",
                    definition.getDraft().getMentionName(), definition.getDraft().getDisplayName(),
                    definition.getDraft().getDescription(), definition.isEnabled() ? 1 : 0,
                    codec.writeConfig(definition.getDraft()),
                    definition.getPublishedRevision() == null ? null
                            : definition.getPublishedRevision().getRevision(),
                    definition.getVersion(), definition.getUpdatedAt().toEpochMilli(),
                    definition.getId(), expectedVersion);
            if (rows != 1) {
                throw new IllegalStateException("stale sub-agent definition: " + definition.getId());
            }
        }
        for (SubAgentRevision revision : definition.getRevisions()) {
            jdbc.update("INSERT OR IGNORE INTO sub_agent_revision "
                            + "(agent_id, revision, config_json, config_hash, schema_version, "
                            + "published_by, published_at) VALUES (?,?,?,?,?,?,?)",
                    definition.getId(), revision.getRevision(),
                    codec.writeConfig(revision.getConfiguration()),
                    revision.getConfigurationHash(), "sub-agent-config@1",
                    revision.getPublishedBy(), revision.getPublishedAt().toEpochMilli());
        }
    }

    @Override
    public void replaceGrants(String agentId, Set<String> userIds,
                              String grantedBy, java.time.Instant grantedAt) {
        jdbc.update("DELETE FROM sub_agent_grant WHERE agent_id=?", agentId);
        for (String userId : userIds) {
            jdbc.update("INSERT INTO sub_agent_grant "
                            + "(agent_id, user_id, granted_by, granted_at) VALUES (?,?,?,?)",
                    agentId, userId, grantedBy, grantedAt.toEpochMilli());
        }
    }

    @Override
    public void delete(String id, long expectedVersion) {
        int rows = jdbc.update(
                "DELETE FROM sub_agent_definition WHERE id=? AND version=?", id, expectedVersion);
        if (rows == 0) {
            if (findById(id).isEmpty()) {
                throw new SubAgentUnavailableException(id);
            }
            throw new SubAgentVersionConflictException(id);
        }
        jdbc.update("DELETE FROM sub_agent_grant WHERE agent_id=?", id);
        jdbc.update("DELETE FROM sub_agent_revision WHERE agent_id=?", id);
    }

    private SubAgentDefinition restore(DefinitionRow row) {
        List<SubAgentRevision> revisions = jdbc.query(
                "SELECT revision, config_json, config_hash, published_by, published_at "
                        + "FROM sub_agent_revision WHERE agent_id=? ORDER BY revision",
                (rs, index) -> new SubAgentRevision(
                        rs.getInt("revision"), codec.readConfig(rs.getString("config_json")),
                        rs.getString("config_hash"), rs.getString("published_by"),
                        Instant.ofEpochMilli(rs.getLong("published_at"))),
                row.id);
        Set<String> grants = new LinkedHashSet<String>(jdbc.queryForList(
                "SELECT user_id FROM sub_agent_grant WHERE agent_id=? ORDER BY user_id",
                String.class, row.id));
        SubAgentDraftConfig draft = codec.readConfig(row.draftJson);
        return SubAgentDefinition.restore(row.id, draft, revisions,
                row.publishedRevision == null ? 0 : row.publishedRevision.intValue(),
                row.enabled, grants, Instant.ofEpochMilli(row.createdAt),
                Instant.ofEpochMilli(row.updatedAt), row.version);
    }

    private DefinitionRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        long published = rs.getLong("published_revision");
        return new DefinitionRow(rs.getString("id"),
                published == 0L ? null : Long.valueOf(published),
                rs.getInt("enabled") != 0, rs.getString("draft_json"),
                rs.getLong("created_at"), rs.getLong("updated_at"), rs.getLong("version"));
    }

    private record DefinitionRow(String id, Long publishedRevision, boolean enabled,
                                 String draftJson, long createdAt, long updatedAt, long version) {
    }
}
