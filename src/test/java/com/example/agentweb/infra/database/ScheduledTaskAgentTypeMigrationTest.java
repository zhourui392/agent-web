package com.example.agentweb.infra.database;

import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.schedule.CronExpression;
import com.example.agentweb.domain.schedule.ScheduledTask;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.infra.schedule.SqliteScheduledTaskRepo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link ScheduledTaskAgentTypeMigration} 与 {@link SqliteScheduledTaskRepo} {@code agent_type} 持久化测试。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class ScheduledTaskAgentTypeMigrationTest {

    @TempDir
    Path tempDir;

    @Test
    void migrate_shouldAddAgentTypeColumnDefaultingExistingRowsToCodexAndPersistAntigravity() {
        String url = "jdbc:sqlite:" + tempDir.resolve("legacy-task.db");
        SingleConnectionDataSource ds = new SingleConnectionDataSource(url, true);
        try {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            jdbc.execute("CREATE TABLE scheduled_task ("
                    + "id TEXT PRIMARY KEY, name TEXT NOT NULL, cron_expr TEXT NOT NULL, "
                    + "prompt TEXT NOT NULL, working_dir TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1, "
                    + "created_at TEXT NOT NULL, updated_at TEXT NOT NULL, last_run_at TEXT, "
                    + "last_session_id TEXT, user_id TEXT)");
            jdbc.update("INSERT INTO scheduled_task (id, name, cron_expr, prompt, working_dir, "
                    + "enabled, created_at, updated_at, user_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    "old-1", "legacy", "0 0 9 * * ?", "hi", "/tmp/w", 1,
                    "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null);

            ScheduledTaskAgentTypeMigration migration = new ScheduledTaskAgentTypeMigration(jdbc);
            migration.migrate();
            migration.migrate();

            SqliteScheduledTaskRepo repo = new SqliteScheduledTaskRepo(
                    jdbc, new CurrentUserProvider(Optional::empty));
            ScheduledTask legacy = repo.findById("old-1");
            assertEquals(AgentType.CODEX, legacy.getAgentType());

            ScheduledTask agyTask = ScheduledTask.create(
                    "agy", CronExpression.parse("0 0 10 * * ?"), "scan",
                    "/tmp/w", null, Instant.parse("2026-12-19T00:00:00Z"));
            agyTask.assignAgentType(AgentType.ANTIGRAVITY, Instant.parse("2026-12-19T00:00:00Z"));
            repo.save(agyTask);

            assertEquals(AgentType.ANTIGRAVITY, repo.findById(agyTask.getId()).getAgentType());
        } finally {
            ds.destroy();
        }
    }
}
