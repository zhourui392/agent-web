package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.DelegationWorktreeJsonCodec;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.Filter;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.OrchestrationMetricsOverview;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.RuntimeComparisonRow;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.infra.database.SqliteOrchestrationMigration;
import com.example.agentweb.infra.subagent.SubAgentJsonCodec;
import com.example.agentweb.support.RealTempDir;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real SQLite integration tests for {@link SqliteOrchestrationMetricsQueryService}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class SqliteOrchestrationMetricsQueryServiceTest {

    @RealTempDir
    Path tempDir;

    @Test
    void returnsZeroedOverviewOnEmptyDatabase() {
        JdbcTemplate jdbc = createDatabase("empty.db");
        SqliteOrchestrationMetricsQueryService service = createService(jdbc);

        OrchestrationMetricsOverview overview = service.overview(Filter.empty());

        assertEquals(0L, overview.totalDelegations());
        assertEquals(0L, overview.terminalDelegations());
        assertEquals(0L, overview.activeDelegations());
        assertEquals(0.0, overview.successRate());
        assertNull(overview.avgDurationMs());
        assertNull(overview.p50DurationMs());
        assertNull(overview.p95DurationMs());
        assertTrue(overview.runtimeComparison().isEmpty());
        assertTrue(overview.roleBreakdown().isEmpty());
        assertTrue(overview.dailyTrend().isEmpty());
        assertTrue(overview.recentFailures().isEmpty());
        assertTrue(overview.planApprovalBreakdown().isEmpty());
    }

    @Test
    void aggregatesMixedRuntimesRetriesVerificationAndConflicts() {
        JdbcTemplate jdbc = createDatabase("mixed.db");
        long base = Instant.parse("2026-12-19T10:00:00Z").toEpochMilli();
        long nextDay = Instant.parse("2026-12-20T10:00:00Z").toEpochMilli();
        seedMixedScenario(jdbc, base, nextDay);
        SqliteOrchestrationMetricsQueryService service = createService(jdbc);

        OrchestrationMetricsOverview all = service.overview(Filter.empty());
        assertEquals(5L, all.totalDelegations());
        assertEquals(4L, all.terminalDelegations());
        assertEquals(1L, all.activeDelegations());
        assertEquals(3L, all.succeededCount());
        assertEquals(1L, all.failedCount());
        assertEquals(0.75, all.successRate());
        assertEquals(2L, all.retryTotalCount());
        assertEquals(1L, all.autoRetryCount());
        assertEquals(1L, all.manualRetryCount());
        assertEquals(1L, all.autoDispatchedCount());
        assertEquals(2L, all.verificationCheckedCount());
        assertEquals(1L, all.verificationPassedCount());
        assertEquals(0.5, all.verificationPassRate());
        assertEquals(1L, all.scopeViolationCount());
        assertEquals(1L, all.mergeConflictCount());
        assertEquals(2750L, all.avgDurationMs());
        assertEquals(2000L, all.p50DurationMs());
        assertEquals(5000L, all.p95DurationMs());
        assertEquals(1L, all.failureByCode().get("RUNTIME_ERROR"));
        assertEquals(1L, all.planApprovalBreakdown().get("APPROVED"));
        assertEquals(1L, all.planApprovalBreakdown().get("NOT_REQUIRED"));
        assertEquals(1, all.recentFailures().size());
        assertEquals("sess-1", all.recentFailures().get(0).sessionId());
        assertRuntimeOrdering(all.runtimeComparison());
    }

    @Test
    void appliesRuntimeWorkspaceAndTimeWindowFilters() {
        JdbcTemplate jdbc = createDatabase("filters.db");
        long base = Instant.parse("2026-12-19T10:00:00Z").toEpochMilli();
        long nextDay = Instant.parse("2026-12-20T10:00:00Z").toEpochMilli();
        seedMixedScenario(jdbc, base, nextDay);
        SqliteOrchestrationMetricsQueryService service = createService(jdbc);

        OrchestrationMetricsOverview antiOnly = service.overview(new Filter(null, null, null, "ANTIGRAVITY"));
        assertEquals(1L, antiOnly.totalDelegations());
        assertEquals("ANTIGRAVITY", antiOnly.runtimeComparison().get(0).agentType());

        OrchestrationMetricsOverview day2Write = service.overview(
                new Filter(nextDay, null, "ISOLATED_WRITE", null));
        assertEquals(1L, day2Write.totalDelegations());
        assertEquals("CODEX", day2Write.runtimeComparison().get(0).agentType());
    }

    private void assertRuntimeOrdering(List<RuntimeComparisonRow> runtimes) {
        assertEquals(3, runtimes.size());
        assertEquals("CODEX", runtimes.get(0).agentType());
        assertEquals("ANTIGRAVITY", runtimes.get(1).agentType());
        assertEquals("UNKNOWN", runtimes.get(2).agentType());
        assertEquals(3L, runtimes.get(0).totalCount());
        assertEquals(1L, runtimes.get(1).totalCount());
    }

    private void seedMixedScenario(JdbcTemplate jdbc, long base, long nextDay) {
        SubAgentJsonCodec snapshotCodec = new SubAgentJsonCodec(new ObjectMapper());
        insertRun(jdbc, "run-1", "sess-1", base);
        insertRun(jdbc, "run-2", "sess-2", nextDay);
        insertPlan(jdbc, "run-1", "APPROVED", base);
        insertPlan(jdbc, "run-2", "NOT_REQUIRED", nextDay);
        String codexSnap = snapshot(snapshotCodec, "agent-codex", "coder", "Coder", AgentType.CODEX);
        String antiSnap = snapshot(snapshotCodec, "agent-anti", "scout", "Scout", AgentType.ANTIGRAVITY);

        insertDelegation(jdbc, new SeedRow("d1", "run-1", "agent-codex", 1, "auto:s1",
                "ISOLATED_WRITE", "SUCCEEDED", codexSnap, null,
                "{\"verificationGate\":{\"passed\":true}}", "INTEGRATED", null, null,
                base, base, base + 1000L));
        insertDelegation(jdbc, new SeedRow("d2", "run-1", "agent-codex", 2, "auto-retry:s1:2",
                "ISOLATED_WRITE", "FAILED", codexSnap, "[\"secret.env\"]",
                "{\"verificationGate\":{\"passed\":false}}", "UNMERGED", "RUNTIME_ERROR", "exit 1",
                base + 2000L, base + 2000L, base + 5000L));
        insertDelegation(jdbc, new SeedRow("d3", "run-1", "agent-codex", 3, "manual-retry:s1:3",
                "ISOLATED_WRITE", "SUCCEEDED", codexSnap, null,
                null, "CONFLICT", null, null,
                nextDay, nextDay, nextDay + 5000L));
        jdbc.update("INSERT INTO agent_delegation_merge_log "
                + "(id, delegation_id, outcome, created_at) VALUES (?,?,?,?)",
                "m1", "d3", "CONFLICT", nextDay + 5500L);
        insertDelegation(jdbc, new SeedRow("d4", "run-2", "agent-anti", 1, "req-4",
                "READ_ONLY", "SUCCEEDED", antiSnap, null,
                null, "NONE", null, null,
                nextDay + 1000L, nextDay + 1000L, nextDay + 3000L));
        insertDelegation(jdbc, new SeedRow("d5", "run-2", "legacy-agent", 2, "req-5",
                "READ_ONLY", "RUNNING", "{bad-json", null,
                null, "NONE", null, null,
                nextDay + 2000L, nextDay + 2000L, null));
    }

    private JdbcTemplate createDatabase(String filename) {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:sqlite:" + tempDir.resolve(filename));
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE chat_run (id TEXT PRIMARY KEY, session_id TEXT NOT NULL, created_at INTEGER)");
        jdbc.execute("CREATE TABLE agent_delegation ("
                + "id TEXT PRIMARY KEY, parent_run_id TEXT NOT NULL, agent_id TEXT NOT NULL, "
                + "sequence_no INTEGER NOT NULL, client_request_id TEXT, workspace_mode TEXT NOT NULL, "
                + "status TEXT NOT NULL, snapshot_json TEXT NOT NULL, scope_violations_json TEXT, "
                + "metadata_json TEXT, integration_status TEXT NOT NULL, failure_code TEXT, "
                + "public_error TEXT, created_at INTEGER NOT NULL, started_at INTEGER, finished_at INTEGER)");
        jdbc.execute("CREATE TABLE agent_delegation_merge_log ("
                + "id TEXT PRIMARY KEY, delegation_id TEXT NOT NULL, outcome TEXT NOT NULL, created_at INTEGER)");
        jdbc.execute("CREATE TABLE agent_orchestration_plan ("
                + "parent_run_id TEXT PRIMARY KEY, approval_status TEXT NOT NULL, created_at INTEGER NOT NULL)");
        new SqliteOrchestrationMigration(jdbc).migrate();
        return jdbc;
    }

    private SqliteOrchestrationMetricsQueryService createService(JdbcTemplate jdbc) {
        return new SqliteOrchestrationMetricsQueryService(
                jdbc,
                new SubAgentJsonCodec(new ObjectMapper()),
                new DelegationWorktreeJsonCodec());
    }

    private String snapshot(SubAgentJsonCodec codec, String agentId, String mention,
                            String displayName, AgentType agentType) {
        SubAgentDraftConfig config = SubAgentDraftConfig.builder()
                .agentType(agentType)
                .mentionName(mention)
                .displayName(displayName)
                .build();
        return codec.writeSnapshot(agentId, 1, mention, displayName, config);
    }

    private void insertRun(JdbcTemplate jdbc, String runId, String sessionId, long createdAt) {
        jdbc.update("INSERT INTO chat_run (id, session_id, created_at) VALUES (?,?,?)",
                runId, sessionId, createdAt);
    }

    private void insertPlan(JdbcTemplate jdbc, String runId, String approvalStatus, long createdAt) {
        jdbc.update("INSERT INTO agent_orchestration_plan (parent_run_id, approval_status, created_at) VALUES (?,?,?)",
                runId, approvalStatus, createdAt);
    }

    private void insertDelegation(JdbcTemplate jdbc, SeedRow row) {
        jdbc.update("INSERT INTO agent_delegation ("
                        + "id, parent_run_id, agent_id, sequence_no, client_request_id, workspace_mode, "
                        + "status, snapshot_json, scope_violations_json, metadata_json, integration_status, "
                        + "failure_code, public_error, created_at, started_at, finished_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                row.id(), row.parentRunId(), row.agentId(), row.sequenceNo(), row.clientRequestId(),
                row.workspaceMode(), row.status(), row.snapshotJson(), row.scopeViolationsJson(),
                row.metadataJson(), row.integrationStatus(), row.failureCode(), row.publicError(),
                row.createdAt(), row.startedAt(), row.finishedAt());
    }

    private record SeedRow(
            String id,
            String parentRunId,
            String agentId,
            int sequenceNo,
            String clientRequestId,
            String workspaceMode,
            String status,
            String snapshotJson,
            String scopeViolationsJson,
            String metadataJson,
            String integrationStatus,
            String failureCode,
            String publicError,
            long createdAt,
            Long startedAt,
            Long finishedAt) {
    }
}
