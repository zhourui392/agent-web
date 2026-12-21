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
import java.util.List;
import java.util.Locale;

/**
 * 幂等解耦历史调用表（{@code sub_agent_invocation}）与动态委派表（{@code agent_delegation}）
 * 对 {@code sub_agent_revision} 的外键约束，使管理员可删除不再使用的子 agent 定义而不丢失历史快照。
 *
 * @author zhourui
 * @since 2026-12-21
 */
@Slf4j
@Component
@DependsOn({"sqliteInitializer", "sqliteOrchestrationMigration"})
public class SubAgentHistoryForeignKeyMigration {

    private static final String SQLITE_PREFIX = "jdbc:sqlite:";
    private static final int FK_CHECK_PARENT_COL = 3;
    private static final DateTimeFormatter BACKUP_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS")
            .withZone(ZoneOffset.UTC);

    private final JdbcTemplate jdbc;

    /**
     * 构造子 agent 历史外键解耦迁移器。
     *
     * @param jdbc SQLite JDBC 模板
     */
    public SubAgentHistoryForeignKeyMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 检查并重建仍引用 {@code sub_agent_revision} 的历史表，完成后校验外键完整性。
     */
    @PostConstruct
    public void migrate() {
        boolean rebuildInvocation = referencesSubAgentRevision("sub_agent_invocation");
        boolean rebuildDelegation = referencesSubAgentRevision("agent_delegation");
        if (!rebuildInvocation && !rebuildDelegation) {
            return;
        }
        Path backupPath = backupDatabaseFileIfApplicable();
        jdbc.execute((ConnectionCallback<Void>) conn -> {
            executeRebuild(conn, rebuildInvocation, rebuildDelegation, backupPath);
            return null;
        });
    }

    private boolean referencesSubAgentRevision(String tableName) {
        List<String> ddlRows = jdbc.queryForList(
                "SELECT sql FROM sqlite_master WHERE type='table' AND name=?",
                String.class, tableName);
        if (ddlRows.isEmpty() || ddlRows.get(0) == null) {
            return false;
        }
        return ddlRows.get(0).toLowerCase(Locale.ROOT).contains("sub_agent_revision");
    }

    private void executeRebuild(Connection conn, boolean rebuildInvocation,
                                boolean rebuildDelegation, Path backupPath) throws SQLException {
        boolean prevAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(true);
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA foreign_keys = OFF");
            conn.setAutoCommit(false);
            try {
                if (rebuildInvocation) {
                    rebuildInvocationTable(stmt);
                }
                if (rebuildDelegation) {
                    rebuildDelegationTable(stmt);
                }
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
                stmt.execute("PRAGMA foreign_keys = ON");
            }
            verifyForeignKeys(stmt, backupPath);
        } finally {
            conn.setAutoCommit(prevAutoCommit);
        }
    }

    private void rebuildInvocationTable(Statement stmt) throws SQLException {
        stmt.execute("DROP TABLE IF EXISTS sub_agent_invocation_migrated");
        stmt.execute(SqliteOrchestrationSchemaDdl.CREATE_SUB_AGENT_INVOCATION_MIGRATED);
        stmt.execute("INSERT INTO sub_agent_invocation_migrated ("
                + SqliteOrchestrationSchemaDdl.SUB_AGENT_INVOCATION_COLUMNS + ") SELECT "
                + SqliteOrchestrationSchemaDdl.SUB_AGENT_INVOCATION_COLUMNS
                + " FROM sub_agent_invocation");
        stmt.execute("DROP TABLE sub_agent_invocation");
        stmt.execute("ALTER TABLE sub_agent_invocation_migrated RENAME TO sub_agent_invocation");
        recreateIndexes(stmt, SqliteOrchestrationSchemaDdl.SUB_AGENT_INVOCATION_INDEXES);
    }

    private void rebuildDelegationTable(Statement stmt) throws SQLException {
        String createMigrated = SqliteOrchestrationSchemaDdl.CREATE_DELEGATION_V2.replaceFirst(
                "CREATE TABLE agent_delegation_v2",
                "CREATE TABLE agent_delegation_migrated");
        stmt.execute("DROP TABLE IF EXISTS agent_delegation_migrated");
        stmt.execute(createMigrated);
        stmt.execute("INSERT INTO agent_delegation_migrated ("
                + SqliteOrchestrationSchemaDdl.DELEGATION_V2_COLUMNS + ") SELECT "
                + SqliteOrchestrationSchemaDdl.DELEGATION_V2_COLUMNS
                + " FROM agent_delegation");
        stmt.execute("DROP TABLE agent_delegation");
        stmt.execute("ALTER TABLE agent_delegation_migrated RENAME TO agent_delegation");
        recreateIndexes(stmt, SqliteOrchestrationSchemaDdl.DELEGATION_V2_INDEXES);
    }

    private void verifyForeignKeys(Statement stmt, Path backupPath) throws SQLException {
        try (ResultSet rs = stmt.executeQuery("PRAGMA foreign_key_check")) {
            if (rs.next()) {
                String msg = "SQLite foreign_key_check failed after sub-agent FK migration "
                        + "(table=" + rs.getString(1) + ", rowid=" + rs.getLong(2)
                        + ", parent=" + rs.getString(FK_CHECK_PARENT_COL)
                        + ", backup=" + backupPath + ")";
                throw new IllegalStateException(msg);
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
        Path backupPath = Path.of(dbPath + ".bak-" + BACKUP_TS.format(Instant.now()));
        try {
            Files.copy(dbPath, backupPath, StandardCopyOption.REPLACE_EXISTING);
            log.info("Created pre-migration SQLite backup: {}", backupPath);
            return backupPath;
        } catch (IOException ex) {
            throw new IllegalStateException(
                    "Failed to back up SQLite DB before migration: " + dbPath, ex);
        }
    }

    private static void recreateIndexes(Statement stmt, List<String> statements)
            throws SQLException {
        for (String sql : statements) {
            stmt.execute(sql);
        }
    }
}
