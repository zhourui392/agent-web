package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.DelegationWorktreeJsonCodec;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec.ExecutionSnapshot;
import com.example.agentweb.infra.orchestration.OrchestrationMetricsAggregator.DelegationSample;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * SQLite read-side implementation of {@link OrchestrationMetricsQueryService}.
 *
 * <p>Decodes runtime identity from {@code snapshot_json} and verification gate outcomes
 * from {@code metadata_json}, tolerating malformed or legacy records gracefully.</p>
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class SqliteOrchestrationMetricsQueryService implements OrchestrationMetricsQueryService {

    private static final String UNKNOWN = "UNKNOWN";
    private static final String UNKNOWN_ROLE = "unknown";
    private static final String EXT_VERIFICATION_GATE = "verificationGate";
    private static final String KEY_PASSED = "passed";

    private final JdbcTemplate jdbc;
    private final SubAgentSnapshotCodec snapshotCodec;
    private final DelegationWorktreeJsonCodec worktreeCodec;

    /**
     * Constructs the SQLite orchestration metrics query service.
     *
     * @param jdbc          Spring JDBC template bound to SQLite
     * @param snapshotCodec codec for decoding {@code snapshot_json}
     * @param worktreeCodec codec for decoding {@code metadata_json} and scope violations
     */
    public SqliteOrchestrationMetricsQueryService(JdbcTemplate jdbc,
                                                  SubAgentSnapshotCodec snapshotCodec,
                                                  DelegationWorktreeJsonCodec worktreeCodec) {
        this.jdbc = jdbc;
        this.snapshotCodec = snapshotCodec;
        this.worktreeCodec = worktreeCodec;
    }

    @Override
    public OrchestrationMetricsOverview overview(Filter filter) {
        Filter effective = filter == null ? Filter.empty() : filter;
        Set<String> conflictedDelegations = loadConflictedDelegationIds();
        List<DelegationSample> samples = loadFilteredSamples(effective, conflictedDelegations);
        Map<String, Long> planApprovals = loadPlanApprovalBreakdown(effective);
        return OrchestrationMetricsAggregator.aggregate(samples, planApprovals, ZoneId.systemDefault());
    }

    private Set<String> loadConflictedDelegationIds() {
        List<String> ids = jdbc.query(
                "SELECT DISTINCT delegation_id FROM agent_delegation_merge_log WHERE outcome='CONFLICT'",
                (rs, rowNum) -> rs.getString(1));
        return ids.isEmpty() ? Collections.emptySet() : new HashSet<>(ids);
    }

    private List<DelegationSample> loadFilteredSamples(Filter filter, Set<String> conflictedIds) {
        StringBuilder sql = new StringBuilder(
                "SELECT d.id, d.parent_run_id, r.session_id, d.agent_id, d.client_request_id, "
                        + "d.workspace_mode, d.status, d.snapshot_json, d.scope_violations_json, "
                        + "d.metadata_json, d.integration_status, d.failure_code, d.public_error, "
                        + "d.created_at, d.started_at, d.finished_at "
                        + "FROM agent_delegation d "
                        + "LEFT JOIN chat_run r ON r.id = d.parent_run_id "
                        + "WHERE 1=1");
        List<Object> args = new ArrayList<>();
        appendLongBound(sql, args, "d.created_at >= ?", filter.createdAfter());
        appendLongBound(sql, args, "d.created_at < ?", filter.createdBefore());
        appendTextMatch(sql, args, "d.workspace_mode = ?", filter.workspaceMode());
        sql.append(" ORDER BY d.created_at DESC");

        String agentTypeFilter = normalizeUpper(filter.agentType());
        List<DelegationSample> rows = jdbc.query(sql.toString(),
                (rs, rowNum) -> mapSample(rs, conflictedIds), args.toArray());
        if (agentTypeFilter == null) {
            return rows;
        }
        return rows.stream()
                .filter(sample -> agentTypeFilter.equalsIgnoreCase(sample.agentType()))
                .toList();
    }

    private Map<String, Long> loadPlanApprovalBreakdown(Filter filter) {
        StringBuilder sql = new StringBuilder(
                "SELECT approval_status, COUNT(*) FROM agent_orchestration_plan WHERE 1=1");
        List<Object> args = new ArrayList<>();
        appendLongBound(sql, args, "created_at >= ?", filter.createdAfter());
        appendLongBound(sql, args, "created_at < ?", filter.createdBefore());
        sql.append(" GROUP BY approval_status");
        Map<String, Long> counts = new LinkedHashMap<>();
        RowCallbackHandler handler = rs -> {
            String key = rs.getString(1);
            counts.put(key == null || key.isBlank() ? UNKNOWN : key, rs.getLong(2));
        };
        jdbc.query(sql.toString(), handler, args.toArray());
        return counts;
    }

    private DelegationSample mapSample(ResultSet rs, Set<String> conflictedIds) throws SQLException {
        String delegationId = rs.getString("id");
        DecodedRole role = decodeRole(rs.getString("snapshot_json"), rs.getString("agent_id"));
        Long startedAt = nullableLong(rs, "started_at");
        Long finishedAt = nullableLong(rs, "finished_at");
        Long durationMs = computeDuration(startedAt, finishedAt);
        boolean hasScopeViolation = !worktreeCodec.readStringList(rs.getString("scope_violations_json")).isEmpty();
        Boolean verificationPassed = extractVerificationPassed(rs.getString("metadata_json"));
        return new DelegationSample(
                delegationId,
                rs.getString("parent_run_id"),
                rs.getString("session_id"),
                role.mentionName(),
                role.displayName(),
                role.agentType(),
                rs.getString("workspace_mode"),
                rs.getString("status"),
                rs.getString("client_request_id"),
                rs.getString("failure_code"),
                rs.getString("public_error"),
                rs.getString("integration_status"),
                hasScopeViolation,
                conflictedIds.contains(delegationId),
                verificationPassed,
                rs.getLong("created_at"),
                durationMs);
    }

    private DecodedRole decodeRole(String snapshotJson, String fallbackAgentId) {
        String fallbackMention = fallbackText(fallbackAgentId, UNKNOWN_ROLE);
        if (isBlank(snapshotJson)) {
            return new DecodedRole(fallbackMention, fallbackMention, UNKNOWN);
        }
        try {
            ExecutionSnapshot snapshot = snapshotCodec.readSnapshot(snapshotJson);
            if (snapshot == null) {
                return new DecodedRole(fallbackMention, fallbackMention, UNKNOWN);
            }
            String mention = fallbackText(snapshot.mentionName(), fallbackMention);
            String display = fallbackText(snapshot.displayName(), mention);
            return new DecodedRole(mention, display, extractAgentType(snapshot));
        } catch (RuntimeException ignored) {
            return new DecodedRole(fallbackMention, fallbackMention, UNKNOWN);
        }
    }

    private static String extractAgentType(ExecutionSnapshot snapshot) {
        if (snapshot.configuration() == null || snapshot.configuration().getAgentType() == null) {
            return UNKNOWN;
        }
        return snapshot.configuration().getAgentType().name();
    }

    private static String fallbackText(String value, String fallback) {
        return isBlank(value) ? fallback : value;
    }

    private Boolean extractVerificationPassed(String metadataJson) {
        Map<String, Object> extensions = worktreeCodec.readExtensions(metadataJson);
        Object rawGate = extensions.get(EXT_VERIFICATION_GATE);
        if (!(rawGate instanceof Map<?, ?> gateMap)) {
            return null;
        }
        Object passed = gateMap.get(KEY_PASSED);
        if (passed instanceof Boolean flag) {
            return flag;
        }
        return null;
    }

    private static Long computeDuration(Long startedAt, Long finishedAt) {
        if (startedAt == null || finishedAt == null || finishedAt < startedAt) {
            return null;
        }
        return finishedAt - startedAt;
    }

    private static void appendLongBound(StringBuilder sql, List<Object> args, String clause, Long value) {
        if (value != null) {
            sql.append(" AND ").append(clause);
            args.add(value);
        }
    }

    private static void appendTextMatch(StringBuilder sql, List<Object> args, String clause, String value) {
        String normalized = normalizeUpper(value);
        if (normalized != null) {
            sql.append(" AND ").append(clause);
            args.add(normalized);
        }
    }

    private static String normalizeUpper(String value) {
        if (isBlank(value)) {
            return null;
        }
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    /**
     * Role metadata decoded from {@code snapshot_json}.
     *
     * @param mentionName role mention name
     * @param displayName role display name
     * @param agentType   runtime identifier
     * @since 2026-12-20
     */
    private record DecodedRole(String mentionName, String displayName, String agentType) {
    }
}
