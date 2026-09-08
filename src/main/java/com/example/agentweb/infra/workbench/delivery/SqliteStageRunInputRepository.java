package com.example.agentweb.infra.workbench.delivery;

import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.delivery.ManagedArtifactSourceKind;
import com.example.agentweb.domain.workbench.delivery.StageRunInput;
import com.example.agentweb.domain.workbench.delivery.StageRunInputRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * 阶段 Run 固定输入绑定 SQLite 仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
@Repository
public class SqliteStageRunInputRepository implements StageRunInputRepository {

    private static final String COLUMNS =
            "run_id, workbench_id, artifact_id, revision, source_kind, "
                    + "content_hash, binding_hash, "
                    + "target_stage_instance_identifier, "
                    + "target_conversation_generation, handoff_id";

    private final JdbcTemplate jdbc;

    public SqliteStageRunInputRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void insert(StageRunInput input) {
        jdbc.update(
                "INSERT INTO workbench_stage_run_input (" + COLUMNS
                        + ") VALUES (?,?,?,?,?,?,?,?,?,?)",
                input.getRunId(),
                input.getWorkbenchId().getValue(),
                input.getArtifactId(),
                input.getRevision(),
                input.getSourceKind().name(),
                input.getContentHash(),
                input.getBindingHash(),
                input.getTargetStageInstanceIdentifier(),
                input.getTargetConversationGeneration(),
                input.getHandoffId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StageRunInput> findByRunId(String runId) {
        List<StageRunInput> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_stage_run_input "
                        + "WHERE run_id=?",
                this::map, runId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StageRunInput> findByGeneration(
            WorkbenchId workbenchId,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration) {
        List<StageRunInput> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_stage_run_input "
                        + "WHERE workbench_id=? AND target_stage_instance_identifier=? "
                        + "AND target_conversation_generation=? "
                        + "ORDER BY run_id ASC LIMIT 1",
                this::map, workbenchId.getValue(),
                targetStageInstanceIdentifier, targetConversationGeneration);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private StageRunInput map(ResultSet rs, int rowNum) throws SQLException {
        return StageRunInput.restore(
                rs.getString("run_id"),
                WorkbenchId.of(rs.getString("workbench_id")),
                rs.getString("artifact_id"),
                rs.getLong("revision"),
                ManagedArtifactSourceKind.valueOf(rs.getString("source_kind")),
                rs.getString("content_hash"),
                rs.getString("binding_hash"),
                rs.getString("target_stage_instance_identifier"),
                rs.getLong("target_conversation_generation"),
                rs.getString("handoff_id"));
    }
}
