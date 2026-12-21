package com.example.agentweb.infra.orchestration;

import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.DelegationCleanupStatus;
import com.example.agentweb.domain.orchestration.DelegationIntegrationStatus;
import com.example.agentweb.domain.orchestration.DelegationMergeLogEntry;
import com.example.agentweb.domain.orchestration.DelegationMergeOutcome;
import com.example.agentweb.domain.orchestration.DelegationMergeStrategy;
import com.example.agentweb.domain.orchestration.DelegationStatus;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import com.example.agentweb.infra.database.SqliteInitializer;
import com.example.agentweb.infra.database.SqliteOrchestrationMigration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real SQLite repository tests covering full {@code schema.sql}, multiple
 * delegations of the same role (T11), idempotency, optimistic locking, and merge logs.
 *
 * @author zhourui
 * @since 2026-12-19
 */
class SqliteAgentDelegationRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");

    @TempDir
    Path tempDir;

    private JdbcTemplate jdbc;
    private SqliteAgentDelegationRepository repository;

    @BeforeEach
    void setUp() throws Exception {
        String dbUrl = "jdbc:sqlite:" + tempDir.resolve("test.db");
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource(dbUrl, true);
        jdbc = new JdbcTemplate(dataSource);
        new SqliteInitializer(jdbc).init();
        new SqliteOrchestrationMigration(jdbc).migrate();
        seedParentFixtures();
        repository = new SqliteAgentDelegationRepository(jdbc);
    }

    @Test
    void allowsSameRoleMultipleDelegationsAndSupportsClientRequestIdLookup() {
        AgentDelegation first = createDelegation("del-1", 1, "req-1");
        AgentDelegation second = AgentDelegation.create(AgentDelegation.DelegationState.builder()
                .id("del-2")
                .parentRunId("run-1")
                .agentId("agent-1")
                .revision(1)
                .sequenceNo(2)
                .clientRequestId("req-2")
                .planStepId("step-2")
                .baseDelegationId("del-1")
                .inspectDelegationId("del-0")
                .metadataJson("{\"hookSource\":\"custom\",\"score\":42}")
                .taskPrompt("Task 2")
                .workspaceMode(DelegationWorkspaceMode.ISOLATED_WRITE)
                .snapshotJson("{\"agentId\":\"agent-1\",\"revision\":1}")
                .createdAt(NOW)
                .build());

        repository.save(first);
        repository.save(second);

        List<AgentDelegation> list = repository.findByParentRunId("run-1");
        assertEquals(2, list.size());
        assertEquals("del-1", list.get(0).getId());
        assertEquals("del-2", list.get(1).getId());
        assertEquals("step-2", list.get(1).getPlanStepId());
        assertEquals("del-1", list.get(1).getBaseDelegationId());
        assertEquals("del-0", list.get(1).getInspectDelegationId());
        assertEquals("{\"hookSource\":\"custom\",\"score\":42}", list.get(1).getMetadataJson());
        assertEquals("del-1", repository.findByClientRequestId("run-1", "req-1").orElseThrow().getId());
        assertEquals(2, repository.findAllNonTerminal().size());
    }

    @Test
    void enforcesOptimisticLockAndPersistsMergeLogs() {
        AgentDelegation del = createDelegation("del-opt", 1, null);
        repository.save(del);

        AgentDelegation staleCopy = repository.findById("del-opt").orElseThrow();
        del.bindWorktree("{\"worktreeRoot\":\"/tmp/wt\"}");
        del.markRunning("{\"executionId\":\"e\",\"handleId\":\"h\"}", NOW);
        del.recordResumeId("thread-xyz");
        repository.update(del);

        staleCopy.appendOutput("stale");
        assertThrows(IllegalStateException.class, () -> repository.update(staleCopy));

        AgentDelegation reloaded = repository.findById("del-opt").orElseThrow();
        assertEquals(DelegationStatus.RUNNING, reloaded.getStatus());
        assertEquals("thread-xyz", reloaded.getResumeId());
        assertEquals(DelegationIntegrationStatus.UNMERGED, reloaded.getIntegrationStatus());
        assertEquals(DelegationCleanupStatus.ACTIVE, reloaded.getCleanupStatus());

        repository.recordMergeLog(DelegationMergeLogEntry.builder()
                .id("log-1")
                .delegationId("del-opt")
                .repoRelPath(".")
                .strategy(DelegationMergeStrategy.MERGE_NO_FF)
                .beforeCommit("1111111111111111111111111111111111111111")
                .afterCommit("2222222222222222222222222222222222222222")
                .outcome(DelegationMergeOutcome.INTEGRATED)
                .createdAt(NOW)
                .build());
        List<DelegationMergeLogEntry> logs = repository.findMergeLogs("del-opt");
        assertEquals(1, logs.size());
        assertEquals(DelegationMergeOutcome.INTEGRATED, logs.get(0).getOutcome());
        assertTrue(logs.get(0).getAfterCommit().startsWith("2222"));
    }

    @Test
    void persistsStateMachineDelegationWithNullParentRunIdAndChecksConstraint() {
        long ms = NOW.toEpochMilli();
        jdbc.update("INSERT INTO agent_orchestration_plan "
                        + "(id, parent_run_id, owner_user_id, execution_engine, workflow_state, "
                        + "revision, approval_mode, approval_status, steps_json, created_at, updated_at) "
                        + "VALUES ('sm-plan', NULL, 'user-1', 'STATE_MACHINE', 'EXECUTING_UNITS', "
                        + "1, 'AUTO_EXECUTE', 'NOT_REQUIRED', '[]', ?, ?)", ms, ms);
        int seq = repository.nextSequenceNoForPlan("sm-plan");
        assertEquals(1, seq);

        AgentDelegation del = AgentDelegation.create(AgentDelegation.DelegationState.builder()
                .id("del-sm").planId("sm-plan").stagePhase("EXECUTING_UNITS")
                .unitId("u-1").attemptNo(2).laneId("lane-1")
                .agentId("agent-1").revision(1).sequenceNo(seq)
                .clientRequestId("sm-req-1").taskPrompt("Implement u-1")
                .workspaceMode(DelegationWorkspaceMode.ISOLATED_WRITE)
                .snapshotJson("{}").createdAt(NOW).build());
        repository.save(del);
        del.recordVerdictJson("{\"verdict\":\"PASS\"}");
        repository.update(del);

        assertEquals(2, repository.nextSequenceNoForPlan("sm-plan"));
        AgentDelegation loaded = repository.findByPlanClientRequestId("sm-plan", "sm-req-1").orElseThrow();
        assertEquals("u-1", loaded.getUnitId());
        assertEquals(2, loaded.getAttemptNo());
        assertEquals("lane-1", loaded.getLaneId());
        assertEquals("{\"verdict\":\"PASS\"}", loaded.getVerdictJson());
        assertEquals(1, repository.findByPlanId("sm-plan").size());

        assertThrows(Exception.class, () -> AgentDelegation.create(AgentDelegation.DelegationState.builder()
                .id("del-orphan").agentId("agent-1").revision(1).sequenceNo(1)
                .taskPrompt("No parent").workspaceMode(DelegationWorkspaceMode.READ_ONLY)
                .snapshotJson("{}").createdAt(NOW).build()));
        assertThrows(Exception.class, () -> jdbc.update("INSERT INTO agent_delegation "
                + "(id, parent_run_id, plan_id, agent_id, revision, sequence_no, task_prompt, "
                + "workspace_mode, status, snapshot_json, created_at) "
                + "VALUES ('del-chk', NULL, NULL, 'agent-1', 1, 1, 'bad', 'READ_ONLY', 'PENDING', '{}', ?)", ms));
    }

    private AgentDelegation createDelegation(String id, int seq, String reqId) {
        return AgentDelegation.create(AgentDelegation.DelegationState.builder()
                .id(id)
                .parentRunId("run-1")
                .agentId("agent-1")
                .revision(1)
                .sequenceNo(seq)
                .clientRequestId(reqId)
                .taskPrompt("Task " + seq)
                .workspaceMode(DelegationWorkspaceMode.ISOLATED_WRITE)
                .snapshotJson("{\"agentId\":\"agent-1\",\"revision\":1}")
                .createdAt(NOW)
                .build());
    }

    private void seedParentFixtures() {
        long ms = NOW.toEpochMilli();
        String hash = "a".repeat(64);
        jdbc.update("INSERT INTO chat_session (id, working_dir, agent_type, created_at) "
                + "VALUES ('sess-1', '/tmp/ws', 'CODEX', '2026-12-19')");
        jdbc.update("INSERT INTO chat_message (id, session_id, role, content, timestamp) "
                + "VALUES (1, 'sess-1', 'user', 'go', '2026-12-19')");
        jdbc.update("INSERT INTO chat_run (id, session_id, user_message_id, idempotency_key, status, "
                + "recall_enabled, created_at, updated_at, last_event_seq) "
                + "VALUES ('run-1', 'sess-1', 1, 'idem-1', 'RUNNING', 0, ?, ?, 0)", ms, ms);
        jdbc.update("INSERT INTO sub_agent_definition (id, mention_name, display_name, enabled, "
                + "draft_json, published_revision, version, created_at, updated_at) "
                + "VALUES ('agent-1', 'coder', 'Coder', 1, '{}', 1, 0, ?, ?)", ms, ms);
        jdbc.update("INSERT INTO sub_agent_revision (agent_id, revision, config_json, "
                + "config_hash, schema_version, published_by, published_at) "
                + "VALUES ('agent-1', 1, '{}', ?, 'sub-agent-revision@1', 'admin', ?)", hash, ms);
    }
}
