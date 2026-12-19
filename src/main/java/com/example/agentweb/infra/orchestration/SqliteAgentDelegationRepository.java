package com.example.agentweb.infra.orchestration;

import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.AgentDelegationRepository;
import com.example.agentweb.domain.orchestration.DelegationCleanupStatus;
import com.example.agentweb.domain.orchestration.DelegationIntegrationStatus;
import com.example.agentweb.domain.orchestration.DelegationMergeLogEntry;
import com.example.agentweb.domain.orchestration.DelegationMergeOutcome;
import com.example.agentweb.domain.orchestration.DelegationMergeStrategy;
import com.example.agentweb.domain.orchestration.DelegationStatus;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * SQLite JDBC repository for {@link AgentDelegation} aggregates and
 * {@link DelegationMergeLogEntry} audit records.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Repository
public class SqliteAgentDelegationRepository implements AgentDelegationRepository {

    private static final String COLUMNS =
            "id, parent_run_id, agent_id, revision, sequence_no, client_request_id, "
                    + "resumed_from_id, task_prompt, workspace_mode, status, snapshot_json, "
                    + "runtime_handle_json, resume_id, output_text, worktree_json, "
                    + "integration_status, cleanup_status, failure_code, public_error, "
                    + "version, created_at, started_at, finished_at";

    private final JdbcTemplate jdbc;

    /**
     * Constructs the SQLite delegation repository.
     *
     * @param jdbc Spring JDBC template bound to SQLite
     */
    public SqliteAgentDelegationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(AgentDelegation d) {
        jdbc.update("INSERT INTO agent_delegation (" + COLUMNS + ") "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                d.getId(), d.getParentRunId(), d.getAgentId(), d.getRevision(), d.getSequenceNo(),
                d.getClientRequestId(), d.getResumedFromId(), d.getTaskPrompt(),
                d.getWorkspaceMode().name(), d.getStatus().name(), d.getSnapshotJson(),
                d.getRuntimeHandleJson(), d.getResumeId(), d.getOutputText(), d.getWorktreeJson(),
                d.getIntegrationStatus().name(), d.getCleanupStatus().name(),
                d.getFailureCode(), d.getPublicError(), d.getVersion(),
                d.getCreatedAt().toEpochMilli(), millis(d.getStartedAt()), millis(d.getFinishedAt()));
    }

    @Override
    public Optional<AgentDelegation> findById(String id) {
        List<AgentDelegation> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM agent_delegation WHERE id=?", this::mapDelegation, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<AgentDelegation> findByParentRunId(String parentRunId) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM agent_delegation WHERE parent_run_id=? ORDER BY sequence_no",
                this::mapDelegation, parentRunId);
    }

    @Override
    public Optional<AgentDelegation> findByClientRequestId(String parentRunId, String clientRequestId) {
        List<AgentDelegation> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM agent_delegation WHERE parent_run_id=? AND client_request_id=?",
                this::mapDelegation, parentRunId, clientRequestId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<AgentDelegation> findAllNonTerminal() {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM agent_delegation "
                        + "WHERE status IN ('PENDING','RUNNING','SNAPSHOTTING','CANCEL_REQUESTED') "
                        + "ORDER BY created_at",
                this::mapDelegation);
    }

    @Override
    public void update(AgentDelegation d) {
        long expectedVersion = d.getLoadedVersion();
        int rows = jdbc.update(
                "UPDATE agent_delegation SET status=?, runtime_handle_json=?, resume_id=?, "
                        + "output_text=?, worktree_json=?, integration_status=?, cleanup_status=?, "
                        + "failure_code=?, public_error=?, version=?, started_at=?, finished_at=? "
                        + "WHERE id=? AND version=?",
                d.getStatus().name(), d.getRuntimeHandleJson(), d.getResumeId(),
                d.getOutputText(), d.getWorktreeJson(), d.getIntegrationStatus().name(),
                d.getCleanupStatus().name(), d.getFailureCode(), d.getPublicError(),
                d.getVersion(), millis(d.getStartedAt()), millis(d.getFinishedAt()),
                d.getId(), expectedVersion);
        if (rows != 1) {
            throw new IllegalStateException("Stale agent_delegation version: " + d.getId());
        }
        d.markPersisted();
    }

    @Override
    public void recordMergeLog(DelegationMergeLogEntry entry) {
        jdbc.update("INSERT INTO agent_delegation_merge_log "
                        + "(id, delegation_id, repo_rel_path, strategy, before_commit, "
                        + "after_commit, outcome, conflict_files_json, created_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?)",
                entry.getId(), entry.getDelegationId(), entry.getRepoRelPath(),
                entry.getStrategy().name(), entry.getBeforeCommit(), entry.getAfterCommit(),
                entry.getOutcome().name(), entry.getConflictFilesJson(),
                entry.getCreatedAt().toEpochMilli());
    }

    @Override
    public List<DelegationMergeLogEntry> findMergeLogs(String delegationId) {
        return jdbc.query(
                "SELECT id, delegation_id, repo_rel_path, strategy, before_commit, "
                        + "after_commit, outcome, conflict_files_json, created_at "
                        + "FROM agent_delegation_merge_log WHERE delegation_id=? ORDER BY created_at",
                this::mapMergeLog, delegationId);
    }

    private AgentDelegation mapDelegation(ResultSet rs, int rowNum) throws SQLException {
        return AgentDelegation.restore(AgentDelegation.DelegationState.builder()
                .id(rs.getString("id"))
                .parentRunId(rs.getString("parent_run_id"))
                .agentId(rs.getString("agent_id"))
                .revision(rs.getInt("revision"))
                .sequenceNo(rs.getInt("sequence_no"))
                .clientRequestId(rs.getString("client_request_id"))
                .resumedFromId(rs.getString("resumed_from_id"))
                .taskPrompt(rs.getString("task_prompt"))
                .workspaceMode(DelegationWorkspaceMode.valueOf(rs.getString("workspace_mode")))
                .status(DelegationStatus.valueOf(rs.getString("status")))
                .snapshotJson(rs.getString("snapshot_json"))
                .runtimeHandleJson(rs.getString("runtime_handle_json"))
                .resumeId(rs.getString("resume_id"))
                .outputText(rs.getString("output_text"))
                .worktreeJson(rs.getString("worktree_json"))
                .integrationStatus(DelegationIntegrationStatus.valueOf(rs.getString("integration_status")))
                .cleanupStatus(DelegationCleanupStatus.valueOf(rs.getString("cleanup_status")))
                .failureCode(rs.getString("failure_code"))
                .publicError(rs.getString("public_error"))
                .version(rs.getLong("version"))
                .createdAt(Instant.ofEpochMilli(rs.getLong("created_at")))
                .startedAt(instant(rs, "started_at"))
                .finishedAt(instant(rs, "finished_at"))
                .build());
    }

    private DelegationMergeLogEntry mapMergeLog(ResultSet rs, int rowNum) throws SQLException {
        return DelegationMergeLogEntry.builder()
                .id(rs.getString("id"))
                .delegationId(rs.getString("delegation_id"))
                .repoRelPath(rs.getString("repo_rel_path"))
                .strategy(DelegationMergeStrategy.valueOf(rs.getString("strategy")))
                .beforeCommit(rs.getString("before_commit"))
                .afterCommit(rs.getString("after_commit"))
                .outcome(DelegationMergeOutcome.valueOf(rs.getString("outcome")))
                .conflictFilesJson(rs.getString("conflict_files_json"))
                .createdAt(Instant.ofEpochMilli(rs.getLong("created_at")))
                .build();
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : Instant.ofEpochMilli(value);
    }

    private Long millis(Instant value) {
        return value == null ? null : value.toEpochMilli();
    }
}
