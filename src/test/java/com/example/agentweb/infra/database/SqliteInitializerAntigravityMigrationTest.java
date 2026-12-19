package com.example.agentweb.infra.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证新库与存量老库在 {@code chat_tool_invocation} 上均允许写入 {@code ANTIGRAVITY}。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class SqliteInitializerAntigravityMigrationTest {

    @TempDir
    Path tempDir;

    @Test
    void freshSchema_shouldAllowAntigravityProvider() throws Exception {
        JdbcTemplate jdbc = newJdbc("fresh.db");
        new SqliteInitializer(jdbc).init();
        new ToolInvocationProviderMigration(jdbc).migrate();

        insertInvocation(jdbc, "s-1", "r-1", "ANTIGRAVITY", "call-1");

        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM chat_tool_invocation WHERE provider='ANTIGRAVITY'",
                Integer.class));
        DataAccessException ex = assertThrows(DataAccessException.class,
                () -> insertInvocation(jdbc, "s-2", "r-2", "CLAUDE", "call-2"));
        assertTrue(ex.getMessage().contains("CHECK constraint failed"));
    }

    @Test
    void legacyConstraint_shouldBeMigratedPreservingExistingRows() {
        JdbcTemplate jdbc = newJdbc("legacy.db");
        jdbc.execute("CREATE TABLE chat_tool_invocation ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT NOT NULL, run_id TEXT, "
                + "assistant_message_id INTEGER, provider TEXT NOT NULL, provider_call_id TEXT, "
                + "invocation_index INTEGER NOT NULL, invocation_kind TEXT NOT NULL, "
                + "tool_name TEXT, skill_name TEXT, trigger_source TEXT NOT NULL, "
                + "input_json TEXT, output_text TEXT, status TEXT NOT NULL, "
                + "is_error INTEGER NOT NULL DEFAULT 0, exit_code INTEGER, "
                + "provider_item_type TEXT, provider_status TEXT, "
                + "input_truncated INTEGER NOT NULL DEFAULT 0, "
                + "output_truncated INTEGER NOT NULL DEFAULT 0, output_original_size INTEGER, "
                + "started_at INTEGER, completed_at INTEGER, created_at INTEGER NOT NULL, "
                + "updated_at INTEGER NOT NULL, source TEXT NOT NULL, source_message_id INTEGER, "
                + "migration_confidence TEXT, "
                + "CHECK (provider IN ('CODEX', 'NATIVE')))");
        insertInvocation(jdbc, "s-old", "r-old", "CODEX", "call-old");

        new ToolInvocationProviderMigration(jdbc).migrate();
        insertInvocation(jdbc, "s-new", "r-new", "ANTIGRAVITY", "call-new");

        assertEquals(2, jdbc.queryForObject(
                "SELECT count(*) FROM chat_tool_invocation", Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM chat_tool_invocation WHERE provider='CODEX'",
                Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM chat_tool_invocation WHERE provider='ANTIGRAVITY'",
                Integer.class));
        DataAccessException ex = assertThrows(DataAccessException.class,
                () -> insertInvocation(jdbc, "s-legacy", "r-legacy", "CLAUDE", "call-legacy"));
        assertTrue(ex.getMessage().contains("CHECK constraint failed"));
    }

    private JdbcTemplate newJdbc(String fileName) {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve(fileName));
        return new JdbcTemplate(dataSource);
    }

    private void insertInvocation(JdbcTemplate jdbc, String sessionId, String runId,
                                  String provider, String callId) {
        jdbc.update("INSERT INTO chat_tool_invocation "
                + "(session_id, run_id, provider, provider_call_id, invocation_index, "
                + "invocation_kind, tool_name, skill_name, trigger_source, status, "
                + "created_at, updated_at, source) "
                + "VALUES (?, ?, ?, ?, 1, 'TOOL_USE', 'read_file', NULL, 'AGENT', "
                + "'SUCCEEDED', 1, 1, 'LIVE')",
                sessionId, runId, provider, callId);
    }
}
