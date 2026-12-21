package com.example.agentweb.infra.subagent;

import com.example.agentweb.app.subagent.SubAgentReferenceQueryService.SubAgentDeleteReferences;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link SqliteSubAgentReferenceQueryService} 活动执行与编排模式白名单引用查询测试。
 *
 * @author alex
 * @since 2026-12-21
 */
class SqliteSubAgentReferenceQueryServiceTest {

    @TempDir
    Path tempDir;

    private JdbcTemplate jdbc;
    private SqliteSubAgentReferenceQueryService queryService;

    @BeforeEach
    void setUp() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("refs.db"));
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE sub_agent_invocation (id TEXT PRIMARY KEY, agent_id TEXT NOT NULL, status TEXT NOT NULL)");
        jdbc.execute("CREATE TABLE agent_delegation (id TEXT PRIMARY KEY, agent_id TEXT NOT NULL, status TEXT NOT NULL)");
        jdbc.execute("CREATE TABLE chat_mode (id TEXT PRIMARY KEY, display_name TEXT NOT NULL, orchestration_policy_json TEXT)");
        queryService = new SqliteSubAgentReferenceQueryService(jdbc, new ObjectMapper());
    }

    @Test
    void countsOnlyNonTerminalExecutionsAndMatchesExactAllowListIds() {
        jdbc.update("INSERT INTO sub_agent_invocation VALUES ('i1', 'agent-1', 'RUNNING')");
        jdbc.update("INSERT INTO sub_agent_invocation VALUES ('i2', 'agent-1', 'CANCEL_REQUESTED')");
        jdbc.update("INSERT INTO sub_agent_invocation VALUES ('i3', 'agent-1', 'SUCCEEDED')");
        jdbc.update("INSERT INTO sub_agent_invocation VALUES ('i4', 'agent-10', 'PENDING')");

        jdbc.update("INSERT INTO agent_delegation VALUES ('d1', 'agent-1', 'SNAPSHOTTING')");
        jdbc.update("INSERT INTO agent_delegation VALUES ('d2', 'agent-1', 'FAILED')");
        jdbc.update("INSERT INTO agent_delegation VALUES ('d3', 'agent-10', 'RUNNING')");

        jdbc.update("INSERT INTO chat_mode VALUES ('m1', '匹配模式', ?)",
                "{\"enabled\":true,\"roleScopeMode\":\"ALLOW_LIST\",\"allowedAgentIds\":[\"agent-1\",\"agent-2\"]}");
        jdbc.update("INSERT INTO chat_mode VALUES ('m2', '仅前缀模式', ?)",
                "{\"enabled\":true,\"roleScopeMode\":\"ALLOW_LIST\",\"allowedAgentIds\":[\"agent-10\"]}");
        jdbc.update("INSERT INTO chat_mode VALUES ('m3', '全量授权模式', ?)",
                "{\"enabled\":true,\"roleScopeMode\":\"ALL_GRANTED\",\"allowedAgentIds\":[\"agent-1\"]}");
        jdbc.update("INSERT INTO chat_mode VALUES ('m4', '禁用模式', ?)",
                "{\"enabled\":false,\"roleScopeMode\":\"ALLOW_LIST\",\"allowedAgentIds\":[\"agent-1\"]}");
        jdbc.update("INSERT INTO chat_mode VALUES ('m5', '无策略模式', NULL)");

        SubAgentDeleteReferences refs = queryService.findDeleteReferences("agent-1");

        assertEquals(2, refs.activeInvocationCount());
        assertEquals(1, refs.activeDelegationCount());
        assertEquals(3, refs.totalActiveExecutions());
        assertEquals(List.of("匹配模式"), refs.referencingModeNames());
    }
}
