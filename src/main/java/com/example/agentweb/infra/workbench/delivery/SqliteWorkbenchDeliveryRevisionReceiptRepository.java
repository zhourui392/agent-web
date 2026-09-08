package com.example.agentweb.infra.workbench.delivery;

import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryRevisionReceipt;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryRevisionReceiptRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 候选修订幂等回执 SQLite 仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
@Repository
public class SqliteWorkbenchDeliveryRevisionReceiptRepository
        implements WorkbenchDeliveryRevisionReceiptRepository {

    private static final String COLUMNS =
            "workbench_id, idempotency_key, source_candidate_id, "
                    + "request_fingerprint, new_candidate_id, created_at";

    private final JdbcTemplate jdbc;

    public SqliteWorkbenchDeliveryRevisionReceiptRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void insert(WorkbenchDeliveryRevisionReceipt receipt) {
        jdbc.update(
                "INSERT INTO workbench_delivery_revision_receipt (" + COLUMNS
                        + ") VALUES (?,?,?,?,?,?)",
                receipt.getWorkbenchId().getValue(),
                receipt.getIdempotencyKey(),
                receipt.getSourceCandidateId(),
                receipt.getRequestFingerprint(),
                receipt.getNewCandidateId(),
                receipt.getCreatedAt().toEpochMilli());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkbenchDeliveryRevisionReceipt> findByIdempotencyKey(
            WorkbenchId workbenchId, String idempotencyKey) {
        List<WorkbenchDeliveryRevisionReceipt> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_delivery_revision_receipt "
                        + "WHERE workbench_id=? AND idempotency_key=?",
                this::map, workbenchId.getValue(), idempotencyKey);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private WorkbenchDeliveryRevisionReceipt map(ResultSet rs, int rowNum)
            throws SQLException {
        return WorkbenchDeliveryRevisionReceipt.restore(
                WorkbenchId.of(rs.getString("workbench_id")),
                rs.getString("idempotency_key"),
                rs.getString("source_candidate_id"),
                rs.getString("request_fingerprint"),
                rs.getString("new_candidate_id"),
                Instant.ofEpochMilli(rs.getLong("created_at")));
    }
}
