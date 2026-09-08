package com.example.agentweb.infra.workbench.delivery;

import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.delivery.ManagedArtifactSourceKind;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidateRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidateStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 托管成果候选 SQLite 仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
@Repository
public class SqliteWorkbenchContextCandidateRepository
        implements WorkbenchContextCandidateRepository {

    private static final String COLUMNS =
            "candidate_id, workbench_id, artifact_id, source_kind, "
                    + "source_stage_instance_identifier, source_run_id, "
                    + "contract_id, title, summary, canonical_json, "
                    + "markdown_projection, markdown_template_version, "
                    + "content_hash, status, version, created_at";

    private final JdbcTemplate jdbc;

    public SqliteWorkbenchContextCandidateRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void insert(WorkbenchContextCandidate candidate) {
        jdbc.update(
                "INSERT INTO workbench_context_candidate (" + COLUMNS
                        + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                candidate.getCandidateId(),
                candidate.getWorkbenchId().getValue(),
                candidate.getArtifactId(),
                candidate.getSourceKind().name(),
                candidate.getSourceStageInstanceIdentifier(),
                candidate.getSourceRunId(),
                candidate.getContractId(),
                candidate.getTitle(),
                candidate.getSummary(),
                candidate.getCanonicalJson(),
                candidate.getMarkdownProjection(),
                candidate.getMarkdownTemplateVersion(),
                candidate.getContentHash(),
                candidate.getStatus().name(),
                candidate.getVersion(),
                candidate.getCreatedAt().toEpochMilli());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(WorkbenchContextCandidate candidate, long expectedVersion) {
        int updated = jdbc.update(
                "UPDATE workbench_context_candidate SET status=?, version=? "
                        + "WHERE candidate_id=? AND version=?",
                candidate.getStatus().name(), candidate.getVersion(),
                candidate.getCandidateId(), expectedVersion);
        if (updated != 1) {
            throw new IllegalStateException(
                    "candidate version conflict: " + candidate.getCandidateId());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkbenchContextCandidate> findById(String candidateId) {
        List<WorkbenchContextCandidate> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_context_candidate "
                        + "WHERE candidate_id=?",
                this::map, candidateId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkbenchContextCandidate> findBySourceRunContractHash(
            String sourceRunId, String contractId, String contentHash) {
        List<WorkbenchContextCandidate> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_context_candidate "
                        + "WHERE source_run_id=? AND contract_id=? AND content_hash=?",
                this::map, sourceRunId, contractId, contentHash);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkbenchContextCandidate> listByStage(
            WorkbenchId workbenchId, String stageInstanceIdentifier, int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM workbench_context_candidate "
                        + "WHERE workbench_id=? AND source_stage_instance_identifier=? "
                        + "ORDER BY created_at DESC LIMIT ?",
                this::map, workbenchId.getValue(), stageInstanceIdentifier, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> findMaxRevision(WorkbenchId workbenchId, String artifactId) {
        Long max = jdbc.query(
                "SELECT MAX(revision) AS max_revision FROM workbench_context_revision "
                        + "WHERE workbench_id=? AND artifact_id=?",
                rs -> rs.next() ? (Long) rs.getObject("max_revision") : null,
                workbenchId.getValue(), artifactId);
        return Optional.ofNullable(max);
    }

    private WorkbenchContextCandidate map(ResultSet rs, int rowNum)
            throws SQLException {
        return WorkbenchContextCandidate.restore(
                rs.getString("candidate_id"),
                WorkbenchId.of(rs.getString("workbench_id")),
                rs.getString("artifact_id"),
                ManagedArtifactSourceKind.valueOf(rs.getString("source_kind")),
                rs.getString("source_stage_instance_identifier"),
                rs.getString("source_run_id"),
                rs.getString("contract_id"),
                rs.getString("title"),
                rs.getString("summary"),
                rs.getString("canonical_json"),
                rs.getString("markdown_projection"),
                rs.getString("markdown_template_version"),
                rs.getString("content_hash"),
                WorkbenchContextCandidateStatus.valueOf(rs.getString("status")),
                rs.getLong("version"),
                Instant.ofEpochMilli(rs.getLong("created_at")));
    }
}
