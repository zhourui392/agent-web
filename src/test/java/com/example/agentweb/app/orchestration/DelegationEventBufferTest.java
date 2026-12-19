package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.chatrun.ChatRunLifecycleService;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import com.example.agentweb.infra.database.SqliteInitializer;
import com.example.agentweb.infra.orchestration.SqliteAgentDelegationRepository;
import com.example.agentweb.infra.subagent.SubAgentJsonCodec;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * Concurrency and batching test covering T16: 4 role agents emitting rapid deltas
 * into SQLite with zero {@code SQLITE_BUSY} errors and zero lost characters.
 *
 * @author zhourui
 * @since 2026-12-19
 */
class DelegationEventBufferTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");
    private static final int ROLE_COUNT = 4;
    private static final int CHUNKS_PER_ROLE = 50;
    private static final String CHUNK_PAYLOAD = "x".repeat(200);

    @TempDir
    Path tempDir;

    @Test
    void batchesHighFrequencyConcurrentDeltasWithoutLossOrBusyErrors() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(
                new SingleConnectionDataSource("jdbc:sqlite:" + tempDir.resolve("buffer.db"), true));
        new SqliteInitializer(jdbc).init();
        seedParentFixtures(jdbc);
        SqliteAgentDelegationRepository repo = new SqliteAgentDelegationRepository(jdbc);
        ChatRunLifecycleService lifecycle = mock(ChatRunLifecycleService.class);
        AtomicInteger eventWrites = new AtomicInteger();
        doAnswer(inv -> {
            eventWrites.incrementAndGet();
            return null;
        }).when(lifecycle).append(any(), eq("delegation_delta"), any());

        SubAgentSnapshotCodec codec = new SubAgentJsonCodec(new ObjectMapper());
        DelegationStateStore stateStore = new DelegationStateStore(
                repo, lifecycle, codec, new DelegationWorktreeJsonCodec(), Clock.fixed(NOW, ZoneOffset.UTC));
        DelegationEventBuffer buffer = new DelegationEventBuffer(stateStore);
        try {
            List<String> ids = seedDelegations(repo, codec);
            streamConcurrently(buffer, ids);
            int expectedLen = CHUNKS_PER_ROLE * CHUNK_PAYLOAD.length();
            for (String id : ids) {
                assertEquals(expectedLen, repo.findById(id).orElseThrow().getOutputText().length());
            }
            assertTrue(eventWrites.get() < ROLE_COUNT * CHUNKS_PER_ROLE);
        } finally {
            buffer.close();
        }
    }

    private List<String> seedDelegations(SqliteAgentDelegationRepository repo, SubAgentSnapshotCodec codec) {
        com.example.agentweb.domain.subagent.SubAgentDraftConfig config =
                com.example.agentweb.domain.subagent.SubAgentDraftConfig.builder()
                        .mentionName("coder")
                        .displayName("Coder")
                        .endpoint("https://api.example.com/v1")
                        .model("gpt-5")
                        .reasoningEffort("medium")
                        .credentialReference("sub-agent-secret:TEST")
                        .build();
        String snapshotJson = codec.writeSnapshot("agent-1", 1, "coder", "Coder", config);
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= ROLE_COUNT; i++) {
            String id = "del-" + i;
            ids.add(id);
            repo.save(AgentDelegation.create(AgentDelegation.DelegationState.builder()
                    .id(id)
                    .parentRunId("run-1")
                    .agentId("agent-1")
                    .revision(1)
                    .sequenceNo(i)
                    .taskPrompt("stream")
                    .workspaceMode(DelegationWorkspaceMode.READ_ONLY)
                    .snapshotJson(snapshotJson)
                    .createdAt(NOW)
                    .build()));
        }
        return ids;
    }

    private void streamConcurrently(DelegationEventBuffer buffer, List<String> ids) {
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (String id : ids) {
            futures.add(CompletableFuture.runAsync(() -> {
                for (int c = 0; c < CHUNKS_PER_ROLE; c++) {
                    buffer.append(id, CHUNK_PAYLOAD);
                }
                buffer.flushNow(id);
            }));
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
    }

    private void seedParentFixtures(JdbcTemplate jdbc) {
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
