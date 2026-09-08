package com.example.agentweb.infra.workbench.delivery;

import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContext;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 工作台发布目录 SQLite 仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
@Repository
public class SqliteWorkbenchContextRepository
        implements WorkbenchContextRepository {

    private final JdbcTemplate jdbc;

    public SqliteWorkbenchContextRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkbenchContext> findByWorkbenchId(WorkbenchId workbenchId) {
        if (workbenchId == null) {
            throw new IllegalArgumentException("workbench id is required");
        }
        List<WorkbenchContext> rows = jdbc.query(
                "SELECT workbench_id, version FROM workbench_context "
                        + "WHERE workbench_id=?",
                (rs, rowNum) -> WorkbenchContext.restore(
                        WorkbenchId.of(rs.getString("workbench_id")),
                        rs.getLong("version")),
                workbenchId.getValue());
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void insert(WorkbenchContext context) {
        jdbc.update(
                "INSERT INTO workbench_context(workbench_id, version) VALUES (?,?)",
                context.getWorkbenchId().getValue(), context.getVersion());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(WorkbenchContext context, long expectedVersion) {
        int updated = jdbc.update(
                "UPDATE workbench_context SET version=? "
                        + "WHERE workbench_id=? AND version=?",
                context.getVersion(), context.getWorkbenchId().getValue(),
                expectedVersion);
        if (updated != 1) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.WORKBENCH_HANDOFF_VERSION_CONFLICT,
                    "workbench context version conflict");
        }
    }
}
