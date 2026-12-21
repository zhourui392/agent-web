package com.example.agentweb.infra.database;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Idempotent SQLite migrations for orchestration governance and the v2 backend
 * state-machine schema (table rebuilds with pre-migration backup and FK checks).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Slf4j
@Component
@DependsOn("sqliteInitializer")
public class SqliteOrchestrationMigration {

    private static final String SQLITE_PREFIX = "jdbc:sqlite:";
    private static final int FK_CHECK_PARENT_COL = 3;
    private static final DateTimeFormatter BACKUP_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS")
            .withZone(ZoneOffset.UTC);

    private final JdbcTemplate jdbc;

    /**
     * Constructs the orchestration migration helper.
     *
     * @param jdbc Spring JDBC template bound to SQLite
     */
    public SqliteOrchestrationMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Applies nullable column additions, creates new tables, rebuilds legacy
     * {@code agent_orchestration_plan} and {@code agent_delegation} tables when needed,
     * and verifies foreign-key integrity.
     */
    @PostConstruct
    public void migrate() {
        addLegacyGovernanceColumns();
        createNewTablesAndIndexes();
        boolean planNeedsRebuild = needsPlanV2Rebuild();
        boolean delNeedsRebuild = needsDelegationV2Rebuild();
        if (planNeedsRebuild || delNeedsRebuild) {
            Path backupPath = backupDatabaseFileIfApplicable();
            RebuildContext ctx = new RebuildContext(
                    planNeedsRebuild, delNeedsRebuild, resolveOwnerBackfillExpr(),
                    tableColumns("agent_orchestration_plan").contains("step_checkpoints_json"),
                    tableColumns("agent_delegation"), backupPath);
            jdbc.execute((ConnectionCallback<Void>) conn -> {
                executeRebuildOnConnection(conn, ctx);
                return null;
            });
        }
        ensureV2IndexesIfColumnsPresent();
    }

    private void addLegacyGovernanceColumns() {
        addColumnIfMissing("agent_delegation", "scope_policy_json TEXT");
        addColumnIfMissing("agent_delegation", "scope_violations_json TEXT");
        addColumnIfMissing("agent_delegation", "execution_audit_json TEXT");
        addColumnIfMissing("agent_delegation", "metadata_json TEXT");
        addColumnIfMissing("agent_orchestration_plan", "step_checkpoints_json TEXT");
        createIndexIfMissing("CREATE INDEX IF NOT EXISTS idx_agent_delegation_created "
                + "ON agent_delegation(created_at DESC)");
    }

    private void createNewTablesAndIndexes() {
        for (String ddl : SqliteOrchestrationSchemaDdl.NEW_TABLES) {
            jdbc.execute(ddl);
        }
        for (String idx : SqliteOrchestrationSchemaDdl.NEW_TABLE_INDEXES) {
            jdbc.execute(idx);
        }
    }

    private boolean needsPlanV2Rebuild() {
        Set<String> cols = tableColumns("agent_orchestration_plan");
        return !cols.isEmpty() && !cols.contains("id")
                && cols.contains("revision") && cols.contains("approval_mode")
                && cols.contains("steps_json") && cols.contains("updated_at");
    }

    private boolean needsDelegationV2Rebuild() {
        Set<String> cols = tableColumns("agent_delegation");
        return !cols.isEmpty() && !cols.contains("plan_id")
                && cols.contains("revision") && cols.contains("task_prompt")
                && cols.contains("cleanup_status");
    }

    private void executeRebuildOnConnection(Connection conn, RebuildContext ctx) throws SQLException {
        boolean prevAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(true);
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA foreign_keys = OFF");
            conn.setAutoCommit(false);
            try {
                if (ctx.rebuildPlan()) {
                    rebuildPlanTable(stmt, ctx.ownerExpr(), ctx.hasPlanCheckpoints());
                }
                if (ctx.rebuildDelegation()) {
                    rebuildDelegationTable(stmt, ctx.delCols());
                }
                recreateIndexes(stmt, SqliteOrchestrationSchemaDdl.PLAN_V2_INDEXES);
                recreateIndexes(stmt, SqliteOrchestrationSchemaDdl.DELEGATION_V2_INDEXES);
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
                stmt.execute("PRAGMA foreign_keys = ON");
            }
            verifyForeignKeys(stmt, ctx.backupPath());
        } finally {
            conn.setAutoCommit(prevAutoCommit);
        }
    }

    private void rebuildPlanTable(Statement stmt, String ownerExpr, boolean hasCheckpoints) throws SQLException {
        stmt.execute("DROP TABLE IF EXISTS agent_orchestration_plan_v2");
        stmt.execute(SqliteOrchestrationSchemaDdl.CREATE_PLAN_V2);
        String checkpointCol = hasCheckpoints ? "p.step_checkpoints_json" : "NULL";
        stmt.execute("INSERT INTO agent_orchestration_plan_v2 ("
                + "id, parent_run_id, owner_user_id, execution_engine, hitl_policy, "
                + "revision, summary, approval_mode, approval_status, approval_comment, "
                + "steps_json, step_checkpoints_json, version, created_at, updated_at, decided_at) "
                + "SELECT p.parent_run_id, p.parent_run_id, " + ownerExpr + ", 'LEGACY_MCP', 'TIERED', "
                + "p.revision, p.summary, p.approval_mode, p.approval_status, p.approval_comment, "
                + "p.steps_json, " + checkpointCol + ", p.version, p.created_at, p.updated_at, p.decided_at "
                + "FROM agent_orchestration_plan p");
        stmt.execute("DROP TABLE agent_orchestration_plan");
        stmt.execute("ALTER TABLE agent_orchestration_plan_v2 RENAME TO agent_orchestration_plan");
    }

    private void rebuildDelegationTable(Statement stmt, Set<String> cols) throws SQLException {
        stmt.execute("DROP TABLE IF EXISTS agent_delegation_v2");
        stmt.execute(SqliteOrchestrationSchemaDdl.CREATE_DELEGATION_V2);
        String planExpr = "CASE WHEN EXISTS (SELECT 1 FROM agent_orchestration_plan p "
                + "WHERE p.id = d.parent_run_id) THEN d.parent_run_id ELSE NULL END";
        stmt.execute("INSERT INTO agent_delegation_v2 ("
                + "id, parent_run_id, plan_id, attempt_no, agent_id, revision, sequence_no, "
                + "client_request_id, resumed_from_id, plan_step_id, base_delegation_id, "
                + "inspect_delegation_id, scope_policy_json, scope_violations_json, "
                + "execution_audit_json, metadata_json, task_prompt, workspace_mode, status, "
                + "snapshot_json, runtime_handle_json, resume_id, output_text, worktree_json, "
                + "integration_status, cleanup_status, failure_code, public_error, version, "
                + "created_at, started_at, finished_at) "
                + "SELECT d.id, d.parent_run_id, " + planExpr + ", 1, d.agent_id, d.revision, "
                + "d.sequence_no, d.client_request_id, d.resumed_from_id, d.plan_step_id, "
                + "d.base_delegation_id, d.inspect_delegation_id, "
                + colOrNull(cols, "scope_policy_json") + ", "
                + colOrNull(cols, "scope_violations_json") + ", "
                + colOrNull(cols, "execution_audit_json") + ", "
                + colOrNull(cols, "metadata_json") + ", "
                + "d.task_prompt, d.workspace_mode, d.status, d.snapshot_json, "
                + "d.runtime_handle_json, d.resume_id, d.output_text, d.worktree_json, "
                + "d.integration_status, d.cleanup_status, d.failure_code, d.public_error, "
                + "d.version, d.created_at, d.started_at, d.finished_at "
                + "FROM agent_delegation d");
        stmt.execute("DROP TABLE agent_delegation");
        stmt.execute("ALTER TABLE agent_delegation_v2 RENAME TO agent_delegation");
    }

    private void verifyForeignKeys(Statement stmt, Path backupPath) throws SQLException {
        try (ResultSet rs = stmt.executeQuery("PRAGMA foreign_key_check")) {
            if (rs.next()) {
                String msg = "SQLite foreign_key_check failed after orchestration migration "
                        + "(table=" + rs.getString(1) + ", rowid=" + rs.getLong(2)
                        + ", parent=" + rs.getString(FK_CHECK_PARENT_COL) + ", backup=" + backupPath + ")";
                throw new IllegalStateException(msg);
            }
        }
    }

    private void ensureV2IndexesIfColumnsPresent() {
        if (tableColumns("agent_orchestration_plan").contains("id")) {
            for (String idx : SqliteOrchestrationSchemaDdl.PLAN_V2_INDEXES) {
                createIndexIfMissing(idx);
            }
        }
        if (tableColumns("agent_delegation").contains("plan_id")) {
            for (String idx : SqliteOrchestrationSchemaDdl.DELEGATION_V2_INDEXES) {
                createIndexIfMissing(idx);
            }
        }
    }

    private Path backupDatabaseFileIfApplicable() {
        String url = jdbc.execute((ConnectionCallback<String>) conn -> conn.getMetaData().getURL());
        if (url == null || !url.startsWith(SQLITE_PREFIX)) {
            return null;
        }
        String rawPath = url.substring(SQLITE_PREFIX.length()).split("\\?", 2)[0];
        if (rawPath.isBlank() || ":memory:".equals(rawPath)) {
            return null;
        }
        Path dbPath = Path.of(rawPath);
        if (!Files.isRegularFile(dbPath)) {
            return null;
        }
        String stamp = BACKUP_TS.format(Instant.now());
        Path backupPath = Path.of(dbPath + ".bak-" + stamp);
        try {
            Files.copy(dbPath, backupPath, StandardCopyOption.REPLACE_EXISTING);
            log.info("Created pre-migration SQLite backup: {}", backupPath);
            return backupPath;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to back up SQLite DB before migration: " + dbPath, ex);
        }
    }

    private String resolveOwnerBackfillExpr() {
        Set<String> sessionCols = tableColumns("chat_session");
        Set<String> runCols = tableColumns("chat_run");
        if (sessionCols.contains("user_id") && runCols.contains("session_id")) {
            return "COALESCE((SELECT cs.user_id FROM chat_run cr "
                    + "JOIN chat_session cs ON cs.id = cr.session_id "
                    + "WHERE cr.id = p.parent_run_id), 'legacy')";
        }
        return "'legacy'";
    }

    private Set<String> tableColumns(String table) {
        Set<String> cols = new HashSet<>();
        try {
            jdbc.query("PRAGMA table_info(" + table + ")", rs -> {
                cols.add(rs.getString("name"));
            });
        } catch (Exception ignored) {
            // table absent
        }
        return cols;
    }

    private static String colOrNull(Set<String> cols, String name) {
        return cols.contains(name) ? "d." + name : "NULL";
    }

    private static void recreateIndexes(Statement stmt, List<String> statements) throws SQLException {
        for (String sql : statements) {
            stmt.execute(sql);
        }
    }

    private void createIndexIfMissing(String sql) {
        try {
            jdbc.execute(sql);
        } catch (Exception ignored) {
            // index already exists or table is a minimal test fixture
        }
    }

    private void addColumnIfMissing(String table, String columnDefinition) {
        try {
            jdbc.execute("ALTER TABLE " + table + " ADD COLUMN " + columnDefinition);
        } catch (Exception ignored) {
            // column already exists or table absent
        }
    }

    /** Internal table-rebuild parameters.
     * @param rebuildPlan whether to rebuild plan table
     * @param rebuildDelegation whether to rebuild delegation table
     * @param ownerExpr SQL expression for owner backfill
     * @param hasPlanCheckpoints whether old plan table had checkpoints column
     * @param delCols existing columns on old delegation table
     * @param backupPath pre-migration backup file path
     * @since 2026-12-20 */
    private record RebuildContext(
            boolean rebuildPlan,
            boolean rebuildDelegation,
            String ownerExpr,
            boolean hasPlanCheckpoints,
            Set<String> delCols,
            Path backupPath) {
    }
}
