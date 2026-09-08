package com.example.agentweb.infra.workbench.delivery;

import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollectionCursor;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollectionCursorRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 补收集游标 SQLite 仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
@Repository
public class SqliteWorkbenchDeliveryCollectionCursorRepository
        implements WorkbenchDeliveryCollectionCursorRepository {

    private final JdbcTemplate jdbc;

    public SqliteWorkbenchDeliveryCollectionCursorRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkbenchDeliveryCollectionCursor> find(String cursorName) {
        List<WorkbenchDeliveryCollectionCursor> rows = jdbc.query(
                "SELECT cursor_name, last_finished_at, last_run_id, updated_at "
                        + "FROM workbench_delivery_collection_cursor "
                        + "WHERE cursor_name=?",
                (rs, rowNum) -> WorkbenchDeliveryCollectionCursor.of(
                        rs.getString("cursor_name"),
                        rs.getLong("last_finished_at"),
                        rs.getString("last_run_id"),
                        rs.getLong("updated_at")),
                cursorName);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void upsert(WorkbenchDeliveryCollectionCursor cursor) {
        jdbc.update(
                "INSERT INTO workbench_delivery_collection_cursor("
                        + "cursor_name, last_finished_at, last_run_id, updated_at) "
                        + "VALUES (?,?,?,?) "
                        + "ON CONFLICT(cursor_name) DO UPDATE SET "
                        + "last_finished_at=excluded.last_finished_at, "
                        + "last_run_id=excluded.last_run_id, "
                        + "updated_at=excluded.updated_at",
                cursor.getCursorName(),
                cursor.getLastFinishedAt(),
                cursor.getLastRunId(),
                cursor.getUpdatedAtEpochMillis());
    }
}
