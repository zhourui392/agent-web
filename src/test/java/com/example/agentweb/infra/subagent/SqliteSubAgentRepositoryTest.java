package com.example.agentweb.infra.subagent;

import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentBatchOutcome;
import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentInvocation;
import com.example.agentweb.domain.subagent.SubAgentInvocationStatus;
import com.example.agentweb.domain.subagent.SubAgentUnavailableException;
import com.example.agentweb.domain.subagent.SubAgentVersionConflictException;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 子 agent 定义、发布版本、授权和调用状态的 SQLite 映射测试。
 *
 * @author zhourui
 * @since 2026-11-07
 */
class SqliteSubAgentRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-11-07T00:00:00Z");
    private static final int CONTEXT_WINDOW = 128000;
    private static final int HASH_LENGTH = 64;

    @TempDir Path tempDir;
    private JdbcTemplate jdbc;
    private SqliteSubAgentRepository definitionRepository;
    private SubAgentJsonCodec codec;

    @BeforeEach
    void setUp() {
        SQLiteConfig sqliteConfig = new SQLiteConfig();
        sqliteConfig.enforceForeignKeys(true);
        SQLiteDataSource dataSource = new SQLiteDataSource(sqliteConfig);
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("sub-agent.db"));
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE sub_agent_definition (id TEXT PRIMARY KEY,"
                + "mention_name TEXT NOT NULL UNIQUE,display_name TEXT NOT NULL,"
                + "description TEXT NOT NULL,enabled INTEGER NOT NULL,draft_json TEXT NOT NULL,"
                + "published_revision INTEGER,version INTEGER NOT NULL,"
                + "created_at INTEGER NOT NULL,updated_at INTEGER NOT NULL)");
        jdbc.execute("CREATE TABLE sub_agent_revision (agent_id TEXT NOT NULL,"
                + "revision INTEGER NOT NULL,config_json TEXT NOT NULL,config_hash TEXT NOT NULL,"
                + "schema_version TEXT NOT NULL,published_by TEXT NOT NULL,published_at INTEGER NOT NULL,"
                + "PRIMARY KEY(agent_id,revision),"
                + "FOREIGN KEY(agent_id) REFERENCES sub_agent_definition(id) ON DELETE CASCADE)");
        jdbc.execute("CREATE TABLE sub_agent_grant (agent_id TEXT NOT NULL,user_id TEXT NOT NULL,"
                + "granted_by TEXT NOT NULL,granted_at INTEGER NOT NULL,PRIMARY KEY(agent_id,user_id),"
                + "FOREIGN KEY(agent_id) REFERENCES sub_agent_definition(id) ON DELETE CASCADE)");
        jdbc.execute("CREATE TABLE sub_agent_invocation_batch (run_id TEXT PRIMARY KEY,"
                + "request_hash TEXT NOT NULL,context_json TEXT NOT NULL,outcome TEXT,"
                + "version INTEGER NOT NULL,created_at INTEGER NOT NULL,finished_at INTEGER)");
        jdbc.execute("CREATE TABLE sub_agent_invocation (id TEXT PRIMARY KEY,run_id TEXT NOT NULL,"
                + "agent_id TEXT NOT NULL,revision INTEGER NOT NULL,ordinal INTEGER NOT NULL,"
                + "snapshot_json TEXT NOT NULL,status TEXT NOT NULL,runtime_handle_json TEXT,"
                + "output_text TEXT NOT NULL,failure_code TEXT,public_error TEXT,"
                + "version INTEGER NOT NULL,created_at INTEGER NOT NULL,started_at INTEGER,"
                + "finished_at INTEGER,UNIQUE(run_id,agent_id),UNIQUE(run_id,ordinal))");
        codec = new SubAgentJsonCodec(new ObjectMapper());
        definitionRepository = new SqliteSubAgentRepository(jdbc, codec);
    }

    @Test
    void persistsPublishedRevisionAndActualGrantingAdministrator() {
        SubAgentDefinition definition = SubAgentDefinition.create(
                "agent-1", config(), NOW);
        definitionRepository.save(definition);
        definition.publish(definition.getVersion(), config(), "admin-1", NOW.plusSeconds(1));
        definitionRepository.save(definition);
        definition.replaceGrants(definition.getVersion(), Set.of("user-1"), NOW.plusSeconds(2));
        definitionRepository.save(definition);
        definitionRepository.replaceGrants(
                definition.getId(), definition.getAllowedUserIds(), "admin-2", NOW.plusSeconds(2));

        SubAgentDefinition restored = definitionRepository.findById("agent-1").orElseThrow();

        assertEquals(1, restored.getPublishedRevision().getRevision());
        assertTrue(restored.isAvailableTo("user-1"));
        assertEquals("admin-2", jdbc.queryForObject(
                "SELECT granted_by FROM sub_agent_grant WHERE agent_id='agent-1' AND user_id='user-1'",
                String.class));
    }

    @Test
    void roundTripsWorkspaceAccessAndDefaultsLegacyJsonToInheritYolo() {
        SubAgentDraftConfig readOnly = config().withWorkspaceAccess(SubAgentWorkspaceAccess.READ_ONLY);
        SubAgentDraftConfig isolatedWrite = config().toBuilder()
                .mentionName("coder")
                .workspaceAccess(SubAgentWorkspaceAccess.ISOLATED_WRITE)
                .build();
        SubAgentDefinition definition = SubAgentDefinition.create("agent-ro", readOnly, NOW);
        definitionRepository.save(definition);
        assertEquals(SubAgentWorkspaceAccess.READ_ONLY,
                definitionRepository.findById("agent-ro").orElseThrow().getDraft().getWorkspaceAccess());

        SubAgentDefinition writer = SubAgentDefinition.create("agent-rw", isolatedWrite, NOW);
        definitionRepository.save(writer);
        assertEquals(SubAgentWorkspaceAccess.ISOLATED_WRITE,
                definitionRepository.findById("agent-rw").orElseThrow().getDraft().getWorkspaceAccess());

        String legacyJson = "{\"mentionName\":\"reviewer\",\"displayName\":\"Reviewer\","
                + "\"description\":\"description\",\"endpoint\":\"https://gateway.example/v1\","
                + "\"credentialReference\":\"sub-agent-secret:TEST\",\"model\":\"gpt-5\","
                + "\"reasoningEffort\":\"high\",\"contextWindowTokens\":128000,"
                + "\"skills\":[],\"mcpServers\":[],\"hooks\":[],\"globalPrompt\":\"Review changes.\"}";
        SubAgentDraftConfig restoredLegacy = codec.readConfig(legacyJson);
        assertEquals(SubAgentWorkspaceAccess.INHERIT_YOLO, restoredLegacy.getWorkspaceAccess());
        assertEquals(config().configurationHash(), restoredLegacy.configurationHash());
    }

    @Test
    void roundTripsLocalCodexDefaultConfigWithoutEndpointCredentialModelOrReasoning() {
        SubAgentDraftConfig localConfig = SubAgentDraftConfig.builder()
                .mentionName("local-codex")
                .displayName("Local Codex")
                .description("Uses host codex defaults")
                .globalPrompt("Be concise.")
                .build();
        SubAgentDefinition definition = SubAgentDefinition.create("agent-local", localConfig, NOW);
        definitionRepository.save(definition);
        definition.publish(definition.getVersion(), localConfig, "admin-1", NOW.plusSeconds(1));
        definitionRepository.save(definition);

        SubAgentDefinition restored = definitionRepository.findById("agent-local").orElseThrow();
        SubAgentDraftConfig published = restored.requireRevision(1).getConfiguration();

        assertFalse(published.hasCredentialReference());
        assertEquals("", published.getEndpoint());
        assertEquals("", published.getModel());
        assertEquals("", published.getReasoningEffort());
        assertNull(published.getContextWindowTokens());
        assertEquals(localConfig.configurationHash(), restored.requireRevision(1).getConfigurationHash());
    }

    @Test
    void roundTripsAntigravityAgentTypeAndDefaultsLegacyJsonToCodex() {
        SubAgentDraftConfig agyConfig = SubAgentDraftConfig.builder()
                .agentType(AgentType.ANTIGRAVITY)
                .mentionName("agy-local")
                .displayName("AGY Local")
                .description("Uses host agy defaults")
                .build();
        SubAgentDefinition definition = SubAgentDefinition.create("agent-agy", agyConfig, NOW);
        definitionRepository.save(definition);
        definition.publish(definition.getVersion(), agyConfig, "admin-1", NOW.plusSeconds(1));
        definitionRepository.save(definition);

        SubAgentDefinition restored = definitionRepository.findById("agent-agy").orElseThrow();
        assertEquals(AgentType.ANTIGRAVITY, restored.requireRevision(1).getConfiguration().getAgentType());
        assertEquals(agyConfig.configurationHash(), restored.requireRevision(1).getConfigurationHash());

        String legacyJson = "{\"mentionName\":\"reviewer\",\"displayName\":\"Reviewer\","
                + "\"description\":\"description\",\"endpoint\":\"https://gateway.example/v1\","
                + "\"credentialReference\":\"sub-agent-secret:TEST\",\"model\":\"gpt-5\","
                + "\"reasoningEffort\":\"high\",\"contextWindowTokens\":128000,"
                + "\"skills\":[],\"mcpServers\":[],\"hooks\":[],\"globalPrompt\":\"Review changes.\"}";
        SubAgentDraftConfig restoredLegacy = codec.readConfig(legacyJson);
        assertEquals(AgentType.CODEX, restoredLegacy.getAgentType());
        assertEquals(config().configurationHash(), restoredLegacy.configurationHash());
    }

    @Test
    void persistsInvocationStateAndFinishesBatchOnce() {
        SqliteSubAgentInvocationRepository repository =
                new SqliteSubAgentInvocationRepository(jdbc);
        SubAgentInvocation invocation = new SubAgentInvocation(
                "inv-1", "run-1", "agent-1", 1, 0, "{}", NOW);
        repository.createBatch("run-1", "a".repeat(HASH_LENGTH), "{}", List.of(invocation));
        assertTrue(repository.existsBatch("run-1"));

        SubAgentInvocation loaded = repository.findById("inv-1").orElseThrow();
        assertTrue(loaded.start("{\"executionId\":\"inv-1\",\"handleId\":\"handle-1\"}",
                NOW.plusSeconds(1)));
        repository.update(loaded);
        SubAgentInvocation running = repository.findById("inv-1").orElseThrow();
        assertTrue(running.appendOutput("result"));
        repository.update(running);
        SubAgentInvocation completed = repository.findById("inv-1").orElseThrow();
        assertTrue(completed.succeed(NOW.plusSeconds(2)));
        repository.update(completed);
        repository.finishBatch("run-1", SubAgentBatchOutcome.ALL_SUCCEEDED, NOW.plusSeconds(3));

        assertEquals(SubAgentInvocationStatus.SUCCEEDED,
                repository.findById("inv-1").orElseThrow().getStatus());
        assertEquals("ALL_SUCCEEDED", jdbc.queryForObject(
                "SELECT outcome FROM sub_agent_invocation_batch WHERE run_id='run-1'",
                String.class));
    }

    @Test
    void deletesDefinitionCascadingRevisionsAndGrantsWhilePreservingHistory() {
        SubAgentDefinition definition = SubAgentDefinition.create("agent-del", config(), NOW);
        definitionRepository.save(definition);
        definition.publish(definition.getVersion(), config(), "admin-1", NOW.plusSeconds(1));
        definitionRepository.save(definition);
        definition.replaceGrants(definition.getVersion(), Set.of("user-1"), NOW.plusSeconds(2));
        definitionRepository.save(definition);
        definitionRepository.replaceGrants(
                definition.getId(), definition.getAllowedUserIds(), "admin-1", NOW.plusSeconds(2));
        SqliteSubAgentInvocationRepository invocations = new SqliteSubAgentInvocationRepository(jdbc);
        invocations.createBatch("run-del", "b".repeat(HASH_LENGTH), "{}",
                List.of(new SubAgentInvocation("inv-del", "run-del", "agent-del", 1, 0,
                        "{\"mentionName\":\"reviewer\"}", NOW)));

        assertThrows(SubAgentVersionConflictException.class,
                () -> definitionRepository.delete("agent-del", definition.getVersion() - 1));
        assertThrows(SubAgentUnavailableException.class,
                () -> definitionRepository.delete("missing-agent", 0L));

        definitionRepository.delete("agent-del", definition.getVersion());

        assertTrue(definitionRepository.findById("agent-del").isEmpty());
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM sub_agent_revision WHERE agent_id='agent-del'", Integer.class));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM sub_agent_grant WHERE agent_id='agent-del'", Integer.class));
        assertEquals("{\"mentionName\":\"reviewer\"}",
                invocations.findById("inv-del").orElseThrow().getSnapshotJson());
    }

    private SubAgentDraftConfig config() {
        return SubAgentDraftConfig.builder()
                .mentionName("reviewer")
                .displayName("Reviewer")
                .description("description")
                .endpoint("https://gateway.example/v1")
                .credentialReference("sub-agent-secret:TEST")
                .model("gpt-5")
                .reasoningEffort("high")
                .contextWindowTokens(CONTEXT_WINDOW)
                .globalPrompt("Review changes.")
                .build();
    }
}
