package com.example.agentweb.infra.database;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 为存量 {@code scheduled_task} 表幂等补齐 {@code agent_type} 列，默认值为 {@code CODEX}。
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
@DependsOn("sqliteInitializer")
@Slf4j
public class ScheduledTaskAgentTypeMigration {

    private final JdbcTemplate jdbc;

    /**
     * 构造定时任务 Agent 列迁移组件。
     *
     * @param jdbc SQLite JDBC 模板
     */
    public ScheduledTaskAgentTypeMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 检查并按需为 {@code scheduled_task} 添加 {@code agent_type} 列。 */
    @PostConstruct
    public void migrate() {
        List<String> columns = jdbc.query(
                "PRAGMA table_info(scheduled_task)",
                (rs, rowNum) -> rs.getString("name"));
        if (columns.isEmpty() || columns.contains("agent_type")) {
            return;
        }
        jdbc.execute("ALTER TABLE scheduled_task ADD COLUMN agent_type TEXT NOT NULL DEFAULT 'CODEX'");
        log.info("scheduled_task migrated: added agent_type column defaulting to CODEX");
    }
}
