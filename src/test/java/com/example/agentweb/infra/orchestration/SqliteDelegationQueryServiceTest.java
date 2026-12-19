package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.DelegationWorktreeJsonCodec;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.SessionRunDelegationsView;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import com.example.agentweb.domain.chat.ChatSession;
import com.example.agentweb.domain.chat.SessionRepository;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.infra.database.SqliteInitializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Real SQLite tests for {@link SqliteDelegationQueryService} verifying empty
 * ordinary sessions, grouped multi-run ordering, and cross-user isolation.
 *
 * @author zhourui
 * @since 2026-12-19
 */
class SqliteDelegationQueryServiceTest {

    private static final Instant BASE_TIME = Instant.parse("2026-12-19T12:00:00Z");

    @TempDir
    Path tempDir;

    private JdbcTemplate jdbc;
    private StubUserContext userContext;
    private SqliteDelegationQueryService queryService;

    @BeforeEach
    void setUp() throws Exception {
        String dbUrl = "jdbc:sqlite:" + tempDir.resolve("delegation-query.db");
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource(dbUrl, true);
        jdbc = new JdbcTemplate(dataSource);
        new SqliteInitializer(jdbc).init();
        userContext = new StubUserContext("alice");

        SessionRepository sessionRepo = mock(SessionRepository.class);
        ChatSession aliceSession = new ChatSession("sess-1", AgentType.CODEX, "/tmp/ws", BASE_TIME, new ArrayList<>());
        aliceSession.setUserId("alice");
        ChatSession ordinarySession = new ChatSession("sess-plain", AgentType.CODEX, "/tmp/ws", BASE_TIME, new ArrayList<>());
        ordinarySession.setUserId("alice");
        when(sessionRepo.findById("sess-1")).thenReturn(aliceSession);
        when(sessionRepo.findById("sess-plain")).thenReturn(ordinarySession);

        SubAgentSnapshotCodec snapshotCodec = mock(SubAgentSnapshotCodec.class);
        when(snapshotCodec.readSnapshot(anyString())).thenAnswer(invocation -> {
            String raw = invocation.getArgument(0, String.class);
            if (raw.contains("reviewer")) {
                return new SubAgentSnapshotCodec.ExecutionSnapshot(
                        "agent-r", 1, "reviewer", "Reviewer", null);
            }
            return new SubAgentSnapshotCodec.ExecutionSnapshot(
                    "agent-c", 2, "coder", "Coder", null);
        });

        queryService = new SqliteDelegationQueryService(
                jdbc, sessionRepo, new CurrentUserProvider(userContext),
                snapshotCodec, new DelegationWorktreeJsonCodec());
        seedData();
    }

    @Test
    void returnsEmptyListForOrdinarySessionWithoutDelegations() {
        List<SessionRunDelegationsView> result = queryService.listBySession("sess-plain");
        assertTrue(result.isEmpty());
    }

    @Test
    void groupsAndOrdersDelegationsAcrossRunsIncludingNullAssistantMessage() {
        List<SessionRunDelegationsView> groups = queryService.listBySession("sess-1");

        assertEquals(2, groups.size());
        SessionRunDelegationsView firstRun = groups.get(0);
        assertEquals("run-1", firstRun.runId());
        assertEquals(1L, firstRun.userMessageId());
        assertEquals(2L, firstRun.assistantMessageId());
        assertEquals(2, firstRun.delegations().size());
        assertEquals("del-1", firstRun.delegations().get(0).delegationId());
        assertEquals("reviewer", firstRun.delegations().get(0).mentionName());
        assertEquals("del-2", firstRun.delegations().get(1).delegationId());
        assertEquals("coder", firstRun.delegations().get(1).mentionName());

        SessionRunDelegationsView secondRun = groups.get(1);
        assertEquals("run-2", secondRun.runId());
        assertEquals(3L, secondRun.userMessageId());
        assertNull(secondRun.assistantMessageId());
        assertEquals(1, secondRun.delegations().size());
        assertEquals("del-3", secondRun.delegations().get(0).delegationId());
    }

    @Test
    void rejectsOtherUserAndMissingSession() {
        userContext.userId = "bob";
        assertThrows(IllegalArgumentException.class, () -> queryService.listBySession("sess-1"));
        assertThrows(IllegalArgumentException.class, () -> queryService.listBySession("missing"));
    }

    private void seedData() {
        long ms = BASE_TIME.toEpochMilli();
        String hash = "b".repeat(64);
        jdbc.update("INSERT INTO chat_session (id, working_dir, agent_type, created_at) "
                + "VALUES ('sess-1', '/tmp/ws', 'CODEX', '2026-12-19')");
        jdbc.update("INSERT INTO chat_session (id, working_dir, agent_type, created_at) "
                + "VALUES ('sess-plain', '/tmp/ws', 'CODEX', '2026-12-19')");
        jdbc.update("INSERT INTO chat_message (id, session_id, role, content, timestamp) "
                + "VALUES (1, 'sess-1', 'user', 'q1', '2026-12-19')");
        jdbc.update("INSERT INTO chat_message (id, session_id, role, content, timestamp) "
                + "VALUES (2, 'sess-1', 'assistant', 'a1', '2026-12-19')");
        jdbc.update("INSERT INTO chat_message (id, session_id, role, content, timestamp) "
                + "VALUES (3, 'sess-1', 'user', 'q2', '2026-12-19')");
        jdbc.update("INSERT INTO chat_run (id, session_id, user_message_id, assistant_message_id, "
                + "idempotency_key, status, recall_enabled, created_at, updated_at, last_event_seq) "
                + "VALUES ('run-1', 'sess-1', 1, 2, 'k1', 'SUCCEEDED', 0, ?, ?, 0)", ms, ms);
        jdbc.update("INSERT INTO chat_run (id, session_id, user_message_id, assistant_message_id, "
                + "idempotency_key, status, recall_enabled, created_at, updated_at, last_event_seq) "
                + "VALUES ('run-2', 'sess-1', 3, NULL, 'k2', 'RUNNING', 0, ?, ?, 0)", ms + 1000, ms + 1000);
        jdbc.update("INSERT INTO sub_agent_definition (id, mention_name, display_name, enabled, "
                + "draft_json, published_revision, version, created_at, updated_at) "
                + "VALUES ('agent-r', 'reviewer', 'Reviewer', 1, '{}', 1, 0, ?, ?)", ms, ms);
        jdbc.update("INSERT INTO sub_agent_revision (agent_id, revision, config_json, "
                + "config_hash, schema_version, published_by, published_at) "
                + "VALUES ('agent-r', 1, '{}', ?, 'sub-agent-revision@1', 'admin', ?)", hash, ms);
        jdbc.update("INSERT INTO sub_agent_definition (id, mention_name, display_name, enabled, "
                + "draft_json, published_revision, version, created_at, updated_at) "
                + "VALUES ('agent-c', 'coder', 'Coder', 1, '{}', 2, 0, ?, ?)", ms, ms);
        jdbc.update("INSERT INTO sub_agent_revision (agent_id, revision, config_json, "
                + "config_hash, schema_version, published_by, published_at) "
                + "VALUES ('agent-c', 2, '{}', ?, 'sub-agent-revision@1', 'admin', ?)", hash, ms);

        insertDelegation(new SeedRow("del-2", "run-1", "agent-c", 2, 2, "ISOLATED_WRITE", "SUCCEEDED", "{\"coder\":true}", ms + 20));
        insertDelegation(new SeedRow("del-1", "run-1", "agent-r", 1, 1, "READ_ONLY", "SUCCEEDED", "{\"reviewer\":true}", ms + 10));
        insertDelegation(new SeedRow("del-3", "run-2", "agent-c", 2, 1, "ISOLATED_WRITE", "RUNNING", "{\"coder\":true}", ms + 1010));
    }

    private void insertDelegation(SeedRow row) {
        jdbc.update("INSERT INTO agent_delegation "
                        + "(id, parent_run_id, agent_id, revision, sequence_no, task_prompt, "
                        + "workspace_mode, status, snapshot_json, output_text, integration_status, "
                        + "cleanup_status, version, created_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?, 'NONE', 'NONE', 0, ?)",
                row.id(), row.runId(), row.agentId(), row.rev(), row.seq(), "task",
                row.mode(), row.status(), row.snapshot(), "out-" + row.id(), row.createdAt());
    }

    /**
     * Seed row values for inserting test delegations.
     *
     * @since 2026-12-19
     */
    private record SeedRow(String id, String runId, String agentId, int rev,
                           int seq, String mode, String status, String snapshot, long createdAt) {
    }

    /**
     * Minimal test user context.
     *
     * @since 2026-12-19
     */
    private static final class StubUserContext implements UserContext {

        private String userId;

        private StubUserContext(String userId) {
            this.userId = userId;
        }

        @Override
        public Optional<LoginUser> currentUser() {
            return userId == null ? Optional.empty() : Optional.of(new LoginUser(userId, userId, null));
        }
    }
}
