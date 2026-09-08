package com.example.agentweb.infra.workbench.delivery;

import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.delivery.ManagedArtifactSourceKind;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRevision;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRevisionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 不可变托管成果版本 SQLite 仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
@Repository
public class SqliteWorkbenchContextRevisionRepository
        implements WorkbenchContextRevisionRepository {

    private static final String COLUMNS =
            "workbench_id, artifact_id, revision, source_kind, candidate_id, "
                    + "contract_id, title, summary, canonical_json, "
                    + "markdown_projection, markdown_template_version, "
                    + "content_hash, confirmed_by_owner_id, "
                    + "confirmed_by_owner_name, confirmed_at";

    private final JdbcTemplate jdbc;

    public SqliteWorkbenchContextRevisionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void insert(WorkbenchContextRevision revision) {
        jdbc.update(
                "INSERT INTO workbench_context_revision (" + COLUMNS
                        + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                revision.getWorkbenchId().getValue(),
                revision.getArtifactId(),
                revision.getRevision(),
                revision.getSourceKind().name(),
                revision.getCandidateId(),
                revision.getContractId(),
                revision.getTitle(),
                revision.getSummary(),
                revision.getCanonicalJson(),
                revision.getMarkdownProjection(),
                revision.getMarkdownTemplateVersion(),
                revision.getContentHash(),
                revision.getConfirmedBy().getOwnerId(),
                revision.getConfirmedBy().getOwnerName(),
                revision.getConfirmedAt().toEpochMilli());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkbenchContextRevision> find(
            WorkbenchId workbenchId, String artifactId, long revision) {
        List<WorkbenchContextRevision> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_context_revision "
                        + "WHERE workbench_id=? AND artifact_id=? AND revision=?",
                this::map, workbenchId.getValue(), artifactId, revision);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private WorkbenchContextRevision map(ResultSet rs, int rowNum)
            throws SQLException {
        return WorkbenchContextRevision.restore(
                WorkbenchId.of(rs.getString("workbench_id")),
                rs.getString("artifact_id"),
                rs.getLong("revision"),
                ManagedArtifactSourceKind.valueOf(rs.getString("source_kind")),
                rs.getString("candidate_id"),
                rs.getString("contract_id"),
                rs.getString("title"),
                rs.getString("summary"),
                rs.getString("canonical_json"),
                rs.getString("markdown_projection"),
                rs.getString("markdown_template_version"),
                rs.getString("content_hash"),
                OwnerReference.of(
                        rs.getString("confirmed_by_owner_id"),
                        rs.getString("confirmed_by_owner_name")),
                Instant.ofEpochMilli(rs.getLong("confirmed_at")));
    }
}
