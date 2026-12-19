package com.example.agentweb.infra.subagent;

import com.example.agentweb.domain.subagent.SubAgentBatchOutcome;
import com.example.agentweb.domain.subagent.SubAgentInvocation;
import com.example.agentweb.domain.subagent.SubAgentInvocationRepository;
import com.example.agentweb.domain.subagent.SubAgentInvocationStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 子 agent 父批次和独立调用的 SQLite 仓储。
 *
 * @author alex
 * @since 2026-11-07
 */
@Repository
public class SqliteSubAgentInvocationRepository implements SubAgentInvocationRepository {

    private final JdbcTemplate jdbc;

    public SqliteSubAgentInvocationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean existsBatch(String runId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sub_agent_invocation_batch WHERE run_id=?",
                Integer.class, runId);
        return count != null && count.intValue() > 0;
    }

    @Override
    public void createBatch(String runId, String requestHash, String contextJson,
                            List<SubAgentInvocation> invocations) {
        if (invocations == null || invocations.isEmpty()) {
            throw new IllegalArgumentException("sub-agent invocation batch must not be empty");
        }
        Instant createdAt = invocations.get(0).getCreatedAt();
        jdbc.update("INSERT INTO sub_agent_invocation_batch "
                        + "(run_id, request_hash, context_json, outcome, version, created_at) "
                        + "VALUES (?,?,?,?,?,?)",
                runId, requestHash, contextJson, null, 0, createdAt.toEpochMilli());
        for (SubAgentInvocation invocation : invocations) {
            jdbc.update("INSERT INTO sub_agent_invocation "
                            + "(id, run_id, agent_id, revision, ordinal, snapshot_json, status, "
                            + "runtime_handle_json, output_text, failure_code, public_error, "
                            + "version, created_at, started_at, finished_at) "
                            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    invocation.getId(), runId, invocation.getAgentId(),
                    invocation.getRevision(), invocation.getOrdinal(),
                    invocation.getSnapshotJson(), invocation.getStatus().name(),
                    invocation.getRuntimeHandleJson(), invocation.getOutputText(),
                    invocation.getFailureCode(), invocation.getPublicError(),
                    invocation.getVersion(), invocation.getCreatedAt().toEpochMilli(),
                    millis(invocation.getStartedAt()), millis(invocation.getFinishedAt()));
        }
    }

    @Override
    public List<SubAgentInvocation> findByRunId(String runId) {
        return jdbc.query("SELECT " + columns()
                        + " FROM sub_agent_invocation WHERE run_id=? ORDER BY ordinal",
                this::map, runId);
    }

    @Override
    public Optional<SubAgentInvocation> findById(String invocationId) {
        List<SubAgentInvocation> values = jdbc.query(
                "SELECT " + columns() + " FROM sub_agent_invocation WHERE id=?",
                this::map, invocationId);
        return values.isEmpty() ? Optional.empty() : Optional.of(values.get(0));
    }

    @Override
    public void update(SubAgentInvocation invocation) {
        long expectedVersion = invocation.getVersion() - 1L;
        int rows = jdbc.update("UPDATE sub_agent_invocation SET status=?, "
                        + "runtime_handle_json=?, output_text=?, failure_code=?, "
                        + "public_error=?, version=?, started_at=?, finished_at=? "
                        + "WHERE id=? AND version=?",
                invocation.getStatus().name(), invocation.getRuntimeHandleJson(),
                invocation.getOutputText(), invocation.getFailureCode(),
                invocation.getPublicError(), invocation.getVersion(),
                millis(invocation.getStartedAt()), millis(invocation.getFinishedAt()),
                invocation.getId(), expectedVersion);
        if (rows != 1) {
            throw new IllegalStateException(
                    "stale sub-agent invocation: " + invocation.getId());
        }
    }

    @Override
    public void finishBatch(String runId, SubAgentBatchOutcome outcome,
                            Instant finishedAt) {
        jdbc.update("UPDATE sub_agent_invocation_batch SET outcome=?, "
                        + "finished_at=?, version=version+1 "
                        + "WHERE run_id=? AND outcome IS NULL",
                outcome.name(), finishedAt.toEpochMilli(), runId);
    }

    private SubAgentInvocation map(ResultSet rs, int rowNum) throws SQLException {
        return SubAgentInvocation.restore(
                rs.getString("id"), rs.getString("run_id"),
                rs.getString("agent_id"), rs.getInt("revision"),
                rs.getInt("ordinal"), rs.getString("snapshot_json"),
                SubAgentInvocationStatus.valueOf(rs.getString("status")),
                rs.getString("output_text"), rs.getString("runtime_handle_json"),
                rs.getString("failure_code"), rs.getString("public_error"),
                Instant.ofEpochMilli(rs.getLong("created_at")),
                instant(rs, "started_at"), instant(rs, "finished_at"),
                rs.getLong("version"));
    }

    private String columns() {
        return "id, run_id, agent_id, revision, ordinal, snapshot_json, status, "
                + "runtime_handle_json, output_text, failure_code, public_error, version, "
                + "created_at, started_at, finished_at";
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : Instant.ofEpochMilli(value);
    }

    private Long millis(Instant value) {
        return value == null ? null : Long.valueOf(value.toEpochMilli());
    }
}
