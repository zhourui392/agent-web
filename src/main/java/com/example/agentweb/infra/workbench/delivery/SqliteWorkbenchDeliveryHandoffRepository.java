package com.example.agentweb.infra.workbench.delivery;

import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoff;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoffRepository;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoffStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 成果交接 SQLite 仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
@Repository
public class SqliteWorkbenchDeliveryHandoffRepository
        implements WorkbenchDeliveryHandoffRepository {

    private static final String COLUMNS =
            "handoff_id, workbench_id, artifact_id, artifact_revision, "
                    + "content_hash, target_stage_instance_identifier, "
                    + "target_conversation_generation, request_fingerprint, "
                    + "idempotency_key, target_run_id, confirmed_by_owner_id, "
                    + "confirmed_by_owner_name, submitted_at, status, "
                    + "failure_code, version";

    private final JdbcTemplate jdbc;

    public SqliteWorkbenchDeliveryHandoffRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void insert(WorkbenchDeliveryHandoff handoff) {
        jdbc.update(
                "INSERT INTO workbench_stage_handoff (" + COLUMNS
                        + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                handoff.getHandoffId(),
                handoff.getWorkbenchId().getValue(),
                handoff.getArtifactId(),
                handoff.getArtifactRevision(),
                handoff.getContentHash(),
                handoff.getTargetStageInstanceIdentifier(),
                handoff.getTargetConversationGeneration(),
                handoff.getRequestFingerprint(),
                handoff.getIdempotencyKey(),
                handoff.getTargetRunId(),
                handoff.getConfirmedBy().getOwnerId(),
                handoff.getConfirmedBy().getOwnerName(),
                handoff.getSubmittedAt().toEpochMilli(),
                handoff.getStatus().name(),
                handoff.getFailureCode(),
                handoff.getVersion());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(WorkbenchDeliveryHandoff handoff, long expectedVersion) {
        int updated = jdbc.update(
                "UPDATE workbench_stage_handoff SET status=?, failure_code=?, "
                        + "version=? WHERE handoff_id=? AND version=?",
                handoff.getStatus().name(), handoff.getFailureCode(),
                handoff.getVersion(), handoff.getHandoffId(), expectedVersion);
        if (updated != 1) {
            throw new IllegalStateException(
                    "handoff version conflict: " + handoff.getHandoffId());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkbenchDeliveryHandoff> findById(String handoffId) {
        List<WorkbenchDeliveryHandoff> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_stage_handoff "
                        + "WHERE handoff_id=?",
                this::map, handoffId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkbenchDeliveryHandoff> findByIdempotencyKey(
            WorkbenchId workbenchId, String idempotencyKey) {
        List<WorkbenchDeliveryHandoff> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_stage_handoff "
                        + "WHERE workbench_id=? AND idempotency_key=?",
                this::map, workbenchId.getValue(), idempotencyKey);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkbenchDeliveryHandoff> findByTargetGeneration(
            WorkbenchId workbenchId,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration) {
        List<WorkbenchDeliveryHandoff> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_stage_handoff "
                        + "WHERE workbench_id=? AND target_stage_instance_identifier=? "
                        + "AND target_conversation_generation=?",
                this::map, workbenchId.getValue(),
                targetStageInstanceIdentifier, targetConversationGeneration);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkbenchDeliveryHandoff> findByTargetRunId(String targetRunId) {
        List<WorkbenchDeliveryHandoff> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_stage_handoff "
                        + "WHERE target_run_id=?",
                this::map, targetRunId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private WorkbenchDeliveryHandoff map(ResultSet rs, int rowNum)
            throws SQLException {
        return WorkbenchDeliveryHandoff.restore(
                rs.getString("handoff_id"),
                WorkbenchId.of(rs.getString("workbench_id")),
                rs.getString("artifact_id"),
                rs.getLong("artifact_revision"),
                rs.getString("content_hash"),
                rs.getString("target_stage_instance_identifier"),
                rs.getLong("target_conversation_generation"),
                rs.getString("request_fingerprint"),
                rs.getString("idempotency_key"),
                rs.getString("target_run_id"),
                OwnerReference.of(
                        rs.getString("confirmed_by_owner_id"),
                        rs.getString("confirmed_by_owner_name")),
                Instant.ofEpochMilli(rs.getLong("submitted_at")),
                WorkbenchDeliveryHandoffStatus.valueOf(rs.getString("status")),
                rs.getString("failure_code"),
                rs.getLong("version"));
    }
}
