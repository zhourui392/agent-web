package com.example.agentweb.infra.orchestration;

import com.example.agentweb.infra.database.SqliteOrchestrationMigration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real SQLite upgrade migration tests verifying backup creation, zero row loss,
 * foreign-key integrity, and idempotency for {@link SqliteOrchestrationMigration} (T2).
 *
 * @author zhourui
 * @since 2026-12-20
 */
class SqliteOrchestrationMigrationTest {

    private static final long TS = Instant.parse("2026-12-20T01:00:00Z").toEpochMilli();

    @TempDir
    Path tempDir;

    @Test
    void rebuildsLegacyTablesPreservingAllRowsMergeLogsAndForeignKeys() throws Exception {
        Path dbFile = tempDir.resolve("legacy.db");
        SingleConnectionDataSource ds = new SingleConnectionDataSource("jdbc:sqlite:" + dbFile, true);
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("PRAGMA foreign_keys = ON");
        createLegacySchema(jdbc);
        seedLegacyRows(jdbc);

        SqliteOrchestrationMigration migration = new SqliteOrchestrationMigration(jdbc);
        migration.migrate();
        migration.migrate();

        assertSingleBackupExists();
        assertMigratedRowsAndTables(jdbc);
        assertStateMachineInsertWorks(jdbc);
        ds.destroy();
    }

    private void assertSingleBackupExists() throws Exception {
        try (var files = Files.list(tempDir)) {
            long backupCount = files
                    .filter(p -> p.getFileName().toString().startsWith("legacy.db.bak-"))
                    .count();
            assertEquals(1L, backupCount, "Expected exactly one pre-migration backup file");
        }
    }

    private void assertMigratedRowsAndTables(JdbcTemplate jdbc) {
        List<Map<String, Object>> fkViolations = jdbc.queryForList("PRAGMA foreign_key_check");
        assertTrue(fkViolations.isEmpty(), () -> "Unexpected FK violations: " + fkViolations);

        List<Map<String, Object>> plans = jdbc.queryForList(
                "SELECT id, parent_run_id, owner_user_id, execution_engine, hitl_policy "
                        + "FROM agent_orchestration_plan ORDER BY id");
        assertEquals(1, plans.size());
        assertEquals("run-with-plan", plans.get(0).get("id"));
        assertEquals("run-with-plan", plans.get(0).get("parent_run_id"));
        assertEquals("user-alice", plans.get(0).get("owner_user_id"));
        assertEquals("LEGACY_MCP", plans.get(0).get("execution_engine"));
        assertEquals("TIERED", plans.get(0).get("hitl_policy"));

        List<Map<String, Object>> delegations = jdbc.queryForList(
                "SELECT id, parent_run_id, plan_id, attempt_no FROM agent_delegation ORDER BY id");
        assertEquals(2, delegations.size());
        assertEquals("run-with-plan", delegations.get(0).get("plan_id"));
        assertEquals(1, ((Number) delegations.get(0).get("attempt_no")).intValue());
        assertNull(delegations.get(1).get("plan_id"));

        Integer mergeLogs = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_delegation_merge_log", Integer.class);
        assertEquals(1, mergeLogs);

        for (String table : List.of("lane_service_profile", "lane_workspace",
                "lane_repo_worktree", "orchestration_plan_event")) {
            Integer exists = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name=?",
                    Integer.class, table);
            assertEquals(1, exists, "Missing new table: " + table);
        }
    }

    private void assertStateMachineInsertWorks(JdbcTemplate jdbc) {
        jdbc.update("INSERT INTO agent_orchestration_plan "
                        + "(id, parent_run_id, owner_user_id, title, execution_engine, workflow_state, "
                        + "revision, approval_mode, approval_status, steps_json, created_at, updated_at) "
                        + "VALUES ('sm-1', NULL, 'user-bob', 'Task 1', 'STATE_MACHINE', 'CREATED', "
                        + "1, 'AUTO_EXECUTE', 'NOT_REQUIRED', '[]', ?, ?)", TS, TS);
        jdbc.update("INSERT INTO agent_delegation "
                        + "(id, parent_run_id, plan_id, stage_phase, attempt_no, agent_id, revision, "
                        + "sequence_no, task_prompt, workspace_mode, status, snapshot_json, created_at) "
                        + "VALUES ('del-sm-1', NULL, 'sm-1', 'CLARIFYING', 1, 'agent-1', 1, 1, "
                        + "'Clarify req', 'READ_ONLY', 'PENDING', '{}', ?)", TS);
        assertTrue(jdbc.queryForList("PRAGMA foreign_key_check").isEmpty());
    }

    private void createLegacySchema(JdbcTemplate jdbc) {
        jdbc.execute("CREATE TABLE chat_session (id TEXT PRIMARY KEY, user_id TEXT)");
        jdbc.execute("CREATE TABLE chat_run (id TEXT PRIMARY KEY, session_id TEXT NOT NULL, "
                + "FOREIGN KEY (session_id) REFERENCES chat_session(id) ON DELETE CASCADE)");
        jdbc.execute("CREATE TABLE sub_agent_revision (agent_id TEXT NOT NULL, revision INTEGER NOT NULL, "
                + "PRIMARY KEY (agent_id, revision))");
        jdbc.execute("CREATE TABLE agent_delegation ("
                + "id TEXT PRIMARY KEY, parent_run_id TEXT NOT NULL, agent_id TEXT NOT NULL, "
                + "revision INTEGER NOT NULL CHECK (revision > 0), "
                + "sequence_no INTEGER NOT NULL CHECK (sequence_no > 0), "
                + "client_request_id TEXT, resumed_from_id TEXT, plan_step_id TEXT, "
                + "base_delegation_id TEXT, inspect_delegation_id TEXT, task_prompt TEXT NOT NULL, "
                + "workspace_mode TEXT NOT NULL CHECK (workspace_mode IN ('READ_ONLY','ISOLATED_WRITE')), "
                + "status TEXT NOT NULL, snapshot_json TEXT NOT NULL, runtime_handle_json TEXT, "
                + "resume_id TEXT, output_text TEXT NOT NULL DEFAULT '', worktree_json TEXT, "
                + "integration_status TEXT NOT NULL DEFAULT 'NONE', cleanup_status TEXT NOT NULL DEFAULT 'NONE', "
                + "failure_code TEXT, public_error TEXT, version INTEGER NOT NULL DEFAULT 0, "
                + "created_at INTEGER NOT NULL, started_at INTEGER, finished_at INTEGER, "
                + "UNIQUE (parent_run_id, sequence_no), "
                + "FOREIGN KEY (parent_run_id) REFERENCES chat_run(id) ON DELETE CASCADE, "
                + "FOREIGN KEY (agent_id, revision) REFERENCES sub_agent_revision(agent_id, revision))");
        jdbc.execute("CREATE TABLE agent_delegation_merge_log ("
                + "id TEXT PRIMARY KEY, delegation_id TEXT NOT NULL, repo_rel_path TEXT NOT NULL, "
                + "strategy TEXT NOT NULL, before_commit TEXT NOT NULL, after_commit TEXT, "
                + "outcome TEXT NOT NULL, conflict_files_json TEXT, created_at INTEGER NOT NULL, "
                + "FOREIGN KEY (delegation_id) REFERENCES agent_delegation(id) ON DELETE CASCADE)");
        jdbc.execute("CREATE TABLE agent_orchestration_plan ("
                + "parent_run_id TEXT PRIMARY KEY, revision INTEGER NOT NULL, summary TEXT NOT NULL DEFAULT '', "
                + "approval_mode TEXT NOT NULL, approval_status TEXT NOT NULL, approval_comment TEXT, "
                + "steps_json TEXT NOT NULL, version INTEGER NOT NULL DEFAULT 0, "
                + "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, decided_at INTEGER, "
                + "FOREIGN KEY (parent_run_id) REFERENCES chat_run(id) ON DELETE CASCADE)");
    }

    private void seedLegacyRows(JdbcTemplate jdbc) {
        jdbc.update("INSERT INTO chat_session (id, user_id) VALUES ('sess-1', 'user-alice')");
        jdbc.update("INSERT INTO chat_run (id, session_id) VALUES ('run-with-plan', 'sess-1')");
        jdbc.update("INSERT INTO chat_run (id, session_id) VALUES ('run-no-plan', 'sess-1')");
        jdbc.update("INSERT INTO sub_agent_revision (agent_id, revision) VALUES ('agent-1', 1)");
        jdbc.update("INSERT INTO agent_orchestration_plan "
                + "(parent_run_id, revision, summary, approval_mode, approval_status, steps_json, "
                + "version, created_at, updated_at) "
                + "VALUES ('run-with-plan', 2, 'Legacy summary', 'AUTO_EXECUTE', 'NOT_REQUIRED', "
                + "'[]', 1, ?, ?)", TS, TS);
        jdbc.update("INSERT INTO agent_delegation "
                + "(id, parent_run_id, agent_id, revision, sequence_no, task_prompt, "
                + "workspace_mode, status, snapshot_json, created_at) "
                + "VALUES ('del-1', 'run-with-plan', 'agent-1', 1, 1, 'Do 1', "
                + "'ISOLATED_WRITE', 'SUCCEEDED', '{}', ?)", TS);
        jdbc.update("INSERT INTO agent_delegation "
                + "(id, parent_run_id, agent_id, revision, sequence_no, task_prompt, "
                + "workspace_mode, status, snapshot_json, created_at) "
                + "VALUES ('del-2', 'run-no-plan', 'agent-1', 1, 1, 'Do 2', "
                + "'READ_ONLY', 'SUCCEEDED', '{}', ?)", TS);
        jdbc.update("INSERT INTO agent_delegation_merge_log "
                + "(id, delegation_id, repo_rel_path, strategy, before_commit, after_commit, "
                + "outcome, created_at) VALUES ('ml-1', 'del-1', '.', 'MERGE_NO_FF', "
                + "'aaa', 'bbb', 'INTEGRATED', ?)", TS);
    }
}
