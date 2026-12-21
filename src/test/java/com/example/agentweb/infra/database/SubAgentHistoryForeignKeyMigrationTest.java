package com.example.agentweb.infra.database;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SubAgentHistoryForeignKeyMigration} 解耦历史调用与委派表对不可变版本的外键测试。
 *
 * @author alex
 * @since 2026-12-21
 */
class SubAgentHistoryForeignKeyMigrationTest {

    private static final String HASH = "a".repeat(64);
    private static final long NOW = 1_700_000_000_000L;

    @TempDir
    Path tempDir;

    private Path dbPath;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        dbPath = tempDir.resolve("agent-web.db");
        SQLiteConfig config = new SQLiteConfig();
        config.enforceForeignKeys(true);
        SQLiteDataSource dataSource = new SQLiteDataSource(config);
        dataSource.setUrl("jdbc:sqlite:" + dbPath);
        jdbc = new JdbcTemplate(dataSource);
        createLegacySchema();
        seedData();
    }

    @Test
    void decouplesRevisionForeignKeyWhilePreservingHistoryAndRunCascades() throws Exception {
        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> jdbc.update("DELETE FROM sub_agent_definition WHERE id='agent-1'"));
        assertTrue(String.valueOf(failure.getMessage()).contains("SQLITE_CONSTRAINT_FOREIGNKEY"));

        SubAgentHistoryForeignKeyMigration migration = new SubAgentHistoryForeignKeyMigration(jdbc);
        migration.migrate();
        migration.migrate();

        assertAfterMigrationState();
        assertDeleteAgentPreservesHistory();
        assertDeleteRunCascades();
    }

    private void assertAfterMigrationState() throws Exception {
        assertTrue(jdbc.queryForList("PRAGMA foreign_key_check").isEmpty());
        assertEquals(1, count("sub_agent_invocation"));
        assertEquals(1, count("agent_delegation"));
        assertEquals(1, count("agent_delegation_merge_log"));
        assertIndexesExist(List.of(
                "idx_sub_agent_invocation_run",
                "uk_del_parent_seq",
                "uk_del_plan_seq",
                "uk_del_plan_req",
                "uk_del_parent_req",
                "idx_agent_delegation_parent_status",
                "idx_agent_delegation_created",
                "idx_del_plan_phase"));
        try (Stream<Path> files = Files.list(tempDir)) {
            assertTrue(files.anyMatch(path -> path.getFileName().toString()
                    .startsWith("agent-web.db.bak-")));
        }
    }

    private void assertDeleteAgentPreservesHistory() {
        jdbc.update("DELETE FROM sub_agent_definition WHERE id='agent-1'");
        assertEquals(0, count("sub_agent_definition"));
        assertEquals(0, count("sub_agent_revision"));
        assertEquals(0, count("sub_agent_grant"));
        assertEquals(1, count("sub_agent_invocation"));
        assertEquals(1, count("agent_delegation"));
        assertEquals(1, count("agent_delegation_merge_log"));
        assertEquals("{\"mentionName\":\"wt-codex-reader\"}",
                jdbc.queryForObject("SELECT snapshot_json FROM sub_agent_invocation WHERE id='inv-1'",
                        String.class));
        assertEquals("{\"mentionName\":\"wt-codex-reader\"}",
                jdbc.queryForObject("SELECT snapshot_json FROM agent_delegation WHERE id='del-1'",
                        String.class));
        assertTrue(jdbc.queryForList("PRAGMA foreign_key_check").isEmpty());
    }

    private void assertDeleteRunCascades() {
        jdbc.update("DELETE FROM chat_run WHERE id='run-1'");
        assertEquals(0, count("chat_run"));
        assertEquals(0, count("sub_agent_invocation_batch"));
        assertEquals(0, count("sub_agent_invocation"));
        assertEquals(0, count("agent_delegation"));
        assertEquals(0, count("agent_delegation_merge_log"));
    }

    private void createLegacySchema() {
        jdbc.execute("CREATE TABLE chat_run (id TEXT PRIMARY KEY)");
        jdbc.execute("CREATE TABLE agent_orchestration_plan (id TEXT PRIMARY KEY)");
        createSubAgentTables();
        createLegacyInvocationTable();
        createLegacyDelegationTable();
        createMergeLogTable();
    }

    private void createSubAgentTables() {
        jdbc.execute("""
                CREATE TABLE sub_agent_definition (
                    id                  TEXT PRIMARY KEY,
                    mention_name        TEXT NOT NULL UNIQUE,
                    display_name        TEXT NOT NULL,
                    description         TEXT NOT NULL DEFAULT '',
                    enabled             INTEGER NOT NULL DEFAULT 0 CHECK (enabled IN (0, 1)),
                    draft_json          TEXT NOT NULL,
                    published_revision  INTEGER CHECK (published_revision IS NULL OR published_revision > 0),
                    version             INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
                    created_at          INTEGER NOT NULL,
                    updated_at          INTEGER NOT NULL
                )""");
        jdbc.execute("""
                CREATE TABLE sub_agent_revision (
                    agent_id            TEXT NOT NULL,
                    revision            INTEGER NOT NULL CHECK (revision > 0),
                    config_json         TEXT NOT NULL,
                    config_hash         TEXT NOT NULL,
                    schema_version      TEXT NOT NULL,
                    published_by        TEXT NOT NULL,
                    published_at        INTEGER NOT NULL,
                    PRIMARY KEY (agent_id, revision),
                    FOREIGN KEY (agent_id) REFERENCES sub_agent_definition(id) ON DELETE CASCADE,
                    CHECK (length(config_hash) = 64 AND config_hash NOT GLOB '*[^0-9a-f]*')
                )""");
        jdbc.execute("""
                CREATE TABLE sub_agent_grant (
                    agent_id            TEXT NOT NULL,
                    user_id             TEXT NOT NULL,
                    granted_by          TEXT NOT NULL,
                    granted_at          INTEGER NOT NULL,
                    PRIMARY KEY (agent_id, user_id),
                    FOREIGN KEY (agent_id) REFERENCES sub_agent_definition(id) ON DELETE CASCADE
                )""");
        jdbc.execute("""
                CREATE TABLE sub_agent_invocation_batch (
                    run_id              TEXT PRIMARY KEY,
                    request_hash        TEXT NOT NULL,
                    context_json        TEXT NOT NULL,
                    outcome             TEXT,
                    version             INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
                    created_at          INTEGER NOT NULL,
                    finished_at         INTEGER,
                    FOREIGN KEY (run_id) REFERENCES chat_run(id) ON DELETE CASCADE
                )""");
    }

    private void createLegacyInvocationTable() {
        jdbc.execute("""
                CREATE TABLE sub_agent_invocation (
                    id                  TEXT PRIMARY KEY,
                    run_id              TEXT NOT NULL,
                    agent_id            TEXT NOT NULL,
                    revision            INTEGER NOT NULL,
                    ordinal             INTEGER NOT NULL CHECK (ordinal >= 0),
                    snapshot_json       TEXT NOT NULL,
                    status              TEXT NOT NULL,
                    runtime_handle_json TEXT,
                    output_text         TEXT NOT NULL DEFAULT '',
                    failure_code        TEXT,
                    public_error        TEXT,
                    version             INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
                    created_at          INTEGER NOT NULL,
                    started_at          INTEGER,
                    finished_at         INTEGER,
                    UNIQUE (run_id, agent_id),
                    UNIQUE (run_id, ordinal),
                    FOREIGN KEY (run_id) REFERENCES sub_agent_invocation_batch(run_id) ON DELETE CASCADE,
                    FOREIGN KEY (agent_id, revision)
                        REFERENCES sub_agent_revision(agent_id, revision),
                    CHECK (status IN (
                        'PENDING', 'RUNNING', 'CANCEL_REQUESTED',
                        'SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED'
                    ))
                )""");
        jdbc.execute("CREATE INDEX idx_sub_agent_invocation_run ON sub_agent_invocation(run_id, ordinal)");
    }

    private void createLegacyDelegationTable() {
        jdbc.execute("""
                CREATE TABLE agent_delegation (
                    id                    TEXT    PRIMARY KEY,
                    parent_run_id         TEXT,
                    plan_id               TEXT,
                    stage_phase           TEXT,
                    unit_id               TEXT,
                    attempt_no            INTEGER NOT NULL DEFAULT 1 CHECK (attempt_no >= 1),
                    lane_id               TEXT,
                    verdict_json          TEXT,
                    agent_id              TEXT    NOT NULL,
                    revision              INTEGER NOT NULL CHECK (revision > 0),
                    sequence_no           INTEGER NOT NULL CHECK (sequence_no > 0),
                    client_request_id     TEXT,
                    resumed_from_id       TEXT,
                    plan_step_id          TEXT,
                    base_delegation_id    TEXT,
                    inspect_delegation_id TEXT,
                    scope_policy_json     TEXT,
                    scope_violations_json TEXT,
                    execution_audit_json  TEXT,
                    metadata_json         TEXT,
                    task_prompt           TEXT    NOT NULL,
                    workspace_mode        TEXT    NOT NULL CHECK (workspace_mode IN ('READ_ONLY', 'ISOLATED_WRITE')),
                    status                TEXT    NOT NULL CHECK (status IN (
                                                  'PENDING', 'RUNNING', 'SNAPSHOTTING', 'CANCEL_REQUESTED',
                                                  'SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED')),
                    snapshot_json         TEXT    NOT NULL,
                    runtime_handle_json   TEXT,
                    resume_id             TEXT,
                    output_text           TEXT    NOT NULL DEFAULT '',
                    worktree_json         TEXT,
                    integration_status    TEXT    NOT NULL DEFAULT 'NONE' CHECK (integration_status IN (
                                                  'NONE', 'UNMERGED', 'INTEGRATED', 'CONFLICT', 'DISCARDED')),
                    cleanup_status        TEXT    NOT NULL DEFAULT 'NONE' CHECK (cleanup_status IN (
                                                  'NONE', 'ACTIVE', 'CLEANED', 'CLEANUP_FAILED')),
                    failure_code          TEXT,
                    public_error          TEXT,
                    version               INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
                    created_at            INTEGER NOT NULL,
                    started_at            INTEGER,
                    finished_at           INTEGER,
                    CHECK (parent_run_id IS NOT NULL OR plan_id IS NOT NULL),
                    FOREIGN KEY (parent_run_id) REFERENCES chat_run(id) ON DELETE CASCADE,
                    FOREIGN KEY (plan_id) REFERENCES agent_orchestration_plan(id) ON DELETE CASCADE,
                    FOREIGN KEY (agent_id, revision) REFERENCES sub_agent_revision(agent_id, revision)
                )""");
    }

    private void createMergeLogTable() {
        jdbc.execute("""
                CREATE TABLE agent_delegation_merge_log (
                    id                  TEXT PRIMARY KEY,
                    delegation_id       TEXT NOT NULL,
                    repo_rel_path       TEXT NOT NULL,
                    strategy            TEXT NOT NULL CHECK (strategy IN ('MERGE_NO_FF', 'SQUASH_COMMIT')),
                    before_commit       TEXT NOT NULL,
                    after_commit        TEXT,
                    outcome             TEXT NOT NULL CHECK (outcome IN ('INTEGRATED', 'CONFLICT', 'REJECTED', 'FAILED')),
                    conflict_files_json TEXT,
                    created_at          INTEGER NOT NULL,
                    FOREIGN KEY (delegation_id) REFERENCES agent_delegation(id) ON DELETE CASCADE
                )""");
    }

    private void seedData() {
        jdbc.update("INSERT INTO chat_run (id) VALUES ('run-1')");
        jdbc.update("INSERT INTO agent_orchestration_plan (id) VALUES ('plan-1')");
        jdbc.update("INSERT INTO sub_agent_definition VALUES (?,?,?,?,?,?,?,?,?,?)",
                "agent-1", "wt-codex-reader", "Reader", "", 1, "{}", 1, 1, NOW, NOW);
        jdbc.update("INSERT INTO sub_agent_revision VALUES (?,?,?,?,?,?,?)",
                "agent-1", 1, "{}", HASH, "sub-agent-config@1", "admin", NOW);
        jdbc.update("INSERT INTO sub_agent_grant VALUES (?,?,?,?)",
                "agent-1", "admin", "admin", NOW);
        jdbc.update("INSERT INTO sub_agent_invocation_batch VALUES (?,?,?,?,?,?,?)",
                "run-1", HASH, "{}", "ALL_SUCCEEDED", 1, NOW, NOW);
        jdbc.update("INSERT INTO sub_agent_invocation VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                "inv-1", "run-1", "agent-1", 1, 0, "{\"mentionName\":\"wt-codex-reader\"}",
                "SUCCEEDED", null, "ok", null, null, 1, NOW, NOW, NOW);
        jdbc.update("INSERT INTO agent_delegation "
                        + "(id,parent_run_id,plan_id,attempt_no,agent_id,revision,sequence_no,"
                        + "task_prompt,workspace_mode,status,snapshot_json,output_text,"
                        + "integration_status,cleanup_status,version,created_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                "del-1", "run-1", "plan-1", 1, "agent-1", 1, 1,
                "check", "READ_ONLY", "SUCCEEDED", "{\"mentionName\":\"wt-codex-reader\"}",
                "done", "NONE", "NONE", 1, NOW);
        jdbc.update("INSERT INTO agent_delegation_merge_log VALUES (?,?,?,?,?,?,?,?,?)",
                "log-1", "del-1", "repo", "MERGE_NO_FF", "abc", "def", "INTEGRATED", null, NOW);
    }

    private int count(String table) {
        Integer value = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return value == null ? 0 : value;
    }

    private void assertIndexesExist(List<String> expected) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT name FROM sqlite_master WHERE type='index'");
        List<String> names = rows.stream().map(row -> String.valueOf(row.get("name"))).toList();
        for (String index : expected) {
            assertTrue(names.contains(index), () -> "Missing index: " + index + " in " + names);
        }
    }
}
