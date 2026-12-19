package com.example.agentweb.infra.database;

import jakarta.annotation.PostConstruct;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 存量 SQLite {@code chat_tool_invocation} 表 CHECK 约束升级迁移：允许 {@code ANTIGRAVITY}。
 *
 * <p>新库直接由 {@code schema.sql} 创建包含 {@code ANTIGRAVITY} 的约束；老库在
 * {@link SqliteInitializer} 之后由此组件幂等重建表并恢复全部索引与存量记录。</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
@DependsOn("sqliteInitializer")
public class ToolInvocationProviderMigration {

    private static final String TABLE_COLUMNS =
            "id,session_id,run_id,assistant_message_id,provider,provider_call_id,"
                    + "invocation_index,invocation_kind,tool_name,skill_name,trigger_source,"
                    + "input_json,output_text,status,is_error,exit_code,provider_item_type,"
                    + "provider_status,input_truncated,output_truncated,output_original_size,"
                    + "started_at,completed_at,created_at,updated_at,source,source_message_id,"
                    + "migration_confidence";

    private final JdbcTemplate jdbc;

    /**
     * 构造迁移组件。
     *
     * @param jdbc SQLite JDBC 模板
     */
    public ToolInvocationProviderMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 幂等升级 {@code chat_tool_invocation.provider} 约束以允许 {@code ANTIGRAVITY}。
     */
    @PostConstruct
    public void migrate() {
        List<String> ddlRows = jdbc.queryForList(
                "SELECT sql FROM sqlite_master WHERE type='table' AND name='chat_tool_invocation'",
                String.class);
        if (ddlRows.isEmpty() || ddlRows.get(0) == null
                || ddlRows.get(0).contains("'ANTIGRAVITY'")) {
            return;
        }
        jdbc.execute(newTableSql());
        jdbc.execute("INSERT INTO chat_tool_invocation_new (" + TABLE_COLUMNS + ") "
                + "SELECT " + TABLE_COLUMNS + " FROM chat_tool_invocation");
        jdbc.execute("DROP TABLE chat_tool_invocation");
        jdbc.execute("ALTER TABLE chat_tool_invocation_new RENAME TO chat_tool_invocation");
        recreateUniqueIndexes();
        recreateSecondaryIndexes();
    }

    private String newTableSql() {
        return "CREATE TABLE chat_tool_invocation_new ("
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
                + "CHECK (provider IN ('CLAUDE', 'CODEX', 'ANTIGRAVITY', 'NATIVE')), "
                + "CHECK (invocation_kind IN ('TOOL_USE', 'COMMAND_EXECUTION', 'SKILL')), "
                + "CHECK ((invocation_kind = 'TOOL_USE' AND tool_name IS NOT NULL "
                + "AND skill_name IS NULL) OR (invocation_kind = 'COMMAND_EXECUTION' "
                + "AND tool_name IS NULL AND skill_name IS NULL) "
                + "OR (invocation_kind = 'SKILL' AND tool_name = 'Skill')), "
                + "CHECK (trigger_source IN ('AGENT', 'USER_SLASH')), "
                + "CHECK (status IN ('STARTED', 'SUCCEEDED', 'FAILED', 'INCOMPLETE', 'UNKNOWN')), "
                + "CHECK (source IN ('LIVE', 'HISTORY_MIGRATION')), "
                + "CHECK (migration_confidence IS NULL "
                + "OR migration_confidence IN ('HIGH', 'MEDIUM', 'LOW')), "
                + "CHECK (is_error IN (0, 1)), CHECK (input_truncated IN (0, 1)), "
                + "CHECK (output_truncated IN (0, 1)))";
    }

    private void recreateUniqueIndexes() {
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uk_chat_tool_invocation_provider_call "
                + "ON chat_tool_invocation(session_id, source_message_id, provider_call_id) "
                + "WHERE source_message_id IS NOT NULL AND provider_call_id IS NOT NULL "
                + "AND provider_call_id <> ''");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uk_chat_tool_invocation_live_provider_call "
                + "ON chat_tool_invocation(run_id, provider_call_id) "
                + "WHERE run_id IS NOT NULL AND provider_call_id IS NOT NULL "
                + "AND provider_call_id <> ''");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uk_chat_tool_invocation_message_index "
                + "ON chat_tool_invocation(session_id, source_message_id, invocation_index, "
                + "trigger_source) WHERE source_message_id IS NOT NULL");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uk_chat_tool_invocation_live_index "
                + "ON chat_tool_invocation(run_id, invocation_index, trigger_source) "
                + "WHERE run_id IS NOT NULL");
    }

    private void recreateSecondaryIndexes() {
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_session "
                + "ON chat_tool_invocation(session_id, created_at)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_run "
                + "ON chat_tool_invocation(run_id, invocation_index)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_message "
                + "ON chat_tool_invocation(assistant_message_id)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_tool "
                + "ON chat_tool_invocation(tool_name, created_at)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_skill "
                + "ON chat_tool_invocation(skill_name, created_at) WHERE skill_name IS NOT NULL");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_started "
                + "ON chat_tool_invocation(started_at)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_source_started "
                + "ON chat_tool_invocation(source, started_at)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_kind_started "
                + "ON chat_tool_invocation(invocation_kind, started_at)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_status_started "
                + "ON chat_tool_invocation(status, started_at)");
    }
}
