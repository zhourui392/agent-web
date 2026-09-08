package com.example.agentweb.infra.workbench.delivery;

import com.example.agentweb.domain.workbench.delivery.DeliveryCollectionStatus;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollection;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollectionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 交付收集回执 SQLite 仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
@Repository
public class SqliteWorkbenchDeliveryCollectionRepository
        implements WorkbenchDeliveryCollectionRepository {

    private static final String COLUMNS =
            "run_id, contract_id, status, candidate_id, error_code, "
                    + "attempt_count, next_retry_at, updated_at";

    private final JdbcTemplate jdbc;

    public SqliteWorkbenchDeliveryCollectionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void insert(WorkbenchDeliveryCollection collection) {
        Long nextRetry = collection.getNextRetryAt() == null
                ? null
                : Long.valueOf(collection.getNextRetryAt().toEpochMilli());
        jdbc.update(
                "INSERT INTO workbench_delivery_collection (" + COLUMNS
                        + ") VALUES (?,?,?,?,?,?,?,?)",
                collection.getRunId(),
                collection.getContractId(),
                collection.getStatus().name(),
                collection.getCandidateId(),
                collection.getErrorCode(),
                collection.getAttemptCount(),
                nextRetry,
                collection.getUpdatedAt().toEpochMilli());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(WorkbenchDeliveryCollection collection) {
        Long nextRetry = collection.getNextRetryAt() == null
                ? null
                : Long.valueOf(collection.getNextRetryAt().toEpochMilli());
        int updated = jdbc.update(
                "UPDATE workbench_delivery_collection SET contract_id=?, status=?, "
                        + "candidate_id=?, error_code=?, attempt_count=?, "
                        + "next_retry_at=?, updated_at=? WHERE run_id=?",
                collection.getContractId(),
                collection.getStatus().name(),
                collection.getCandidateId(),
                collection.getErrorCode(),
                collection.getAttemptCount(),
                nextRetry,
                collection.getUpdatedAt().toEpochMilli(),
                collection.getRunId());
        if (updated != 1) {
            throw new IllegalStateException(
                    "delivery collection missing for update: "
                            + collection.getRunId());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkbenchDeliveryCollection> findByRunId(String runId) {
        List<WorkbenchDeliveryCollection> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_delivery_collection "
                        + "WHERE run_id=?",
                this::map, runId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> findUncollectedSucceededRunIds(
            long afterFinishedAt, String afterRunId, int limit) {
        String afterId = afterRunId == null ? "" : afterRunId;
        return jdbc.query(
                "SELECT r.id FROM chat_run r "
                        + "INNER JOIN workbench_stage_run_snapshot snap "
                        + "ON snap.run_id = r.id "
                        + "INNER JOIN workbench_stage st "
                        + "ON st.workbench_id = snap.workbench_id "
                        + "AND st.stage_instance_identifier = "
                        + "snap.stage_instance_identifier "
                        + "AND st.stage_snapshot_hash = snap.stage_snapshot_hash "
                        + "WHERE r.run_origin = 'WORKBENCH' "
                        + "AND r.status = 'SUCCEEDED' "
                        + "AND r.assistant_message_id IS NOT NULL "
                        + "AND r.finished_at IS NOT NULL "
                        + "AND json_extract(st.stage_snapshot_json, "
                        + "'$.deliveryContract.outputKind') IS NOT NULL "
                        + "AND length(trim(json_extract(st.stage_snapshot_json, "
                        + "'$.deliveryContract.outputKind'))) > 0 "
                        + "AND NOT EXISTS ("
                        + "SELECT 1 FROM workbench_delivery_collection c "
                        + "WHERE c.run_id = r.id) "
                        + "AND (r.finished_at > ? OR (r.finished_at = ? "
                        + "AND r.id > ?)) "
                        + "ORDER BY r.finished_at ASC, r.id ASC "
                        + "LIMIT ?",
                (rs, rowNum) -> rs.getString(1),
                afterFinishedAt, afterFinishedAt, afterId, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkbenchDeliveryCollection> findDueRetries(
            Instant now, int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_delivery_collection "
                        + "WHERE status = 'RETRY_PENDING' "
                        + "AND next_retry_at IS NOT NULL "
                        + "AND next_retry_at <= ? "
                        + "ORDER BY next_retry_at ASC, run_id ASC "
                        + "LIMIT ?",
                this::map, now.toEpochMilli(), limit);
    }

    private WorkbenchDeliveryCollection map(ResultSet rs, int rowNum)
            throws SQLException {
        long nextRetryRaw = rs.getLong("next_retry_at");
        Instant nextRetry = rs.wasNull()
                ? null
                : Instant.ofEpochMilli(nextRetryRaw);
        return WorkbenchDeliveryCollection.restore(
                rs.getString("run_id"),
                rs.getString("contract_id"),
                DeliveryCollectionStatus.valueOf(rs.getString("status")),
                rs.getString("candidate_id"),
                rs.getString("error_code"),
                rs.getInt("attempt_count"),
                nextRetry,
                Instant.ofEpochMilli(rs.getLong("updated_at")));
    }
}
