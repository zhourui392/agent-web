package com.example.agentweb.infra.workbench;

import com.example.agentweb.infra.workbench.delivery.SqliteWorkbenchDeliveryCollectionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * T22：未收集 SUCCEEDED WORKBENCH Run 按终态时间／id 排序，排除 CHAT 与已有回执。
 *
 * @author alex
 * @since 2026-09-08
 */
class SqliteWorkbenchDeliveryCollectionQueryTest {

    private static final String HASH = WorkbenchPersistenceFixtures.HASH_A;
    private static final String STAGE_JSON =
            "{\"deliveryContract\":{\"outputKind\":\"requirements.v1\"}}";

    @TempDir
    Path temporaryDirectory;

    private JdbcTemplate jdbc;
    private SqliteWorkbenchDeliveryCollectionRepository repository;

    @BeforeEach
    void setUp() throws Exception {
        jdbc = WorkbenchPersistenceFixtures.initializedJdbc(
                temporaryDirectory.resolve("delivery-collection-query.db"));
        repository = new SqliteWorkbenchDeliveryCollectionRepository(jdbc);
        seedStageScaffold();
    }

    @Test
    void should_OrderByFinishedAtThenRunId_ExcludeChatAndCollected_T22() {
        insertSucceededRun("run-z-early", "WORKBENCH", 100L, 1L);
        insertSucceededRun("run-a-late", "WORKBENCH", 200L, 2L);
        insertSucceededRun("run-chat", "CHAT", 50L, 3L);
        insertSucceededRun("run-collected", "WORKBENCH", 150L, 4L);
        insertSnapshot("run-z-early");
        insertSnapshot("run-a-late");
        insertSnapshot("run-chat");
        insertSnapshot("run-collected");
        jdbc.execute((java.sql.Connection connection) -> {
            try (java.sql.Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys=OFF");
                statement.execute(
                        "INSERT INTO workbench_delivery_collection("
                                + "run_id, contract_id, status, candidate_id, "
                                + "error_code, attempt_count, next_retry_at, "
                                + "updated_at) VALUES ("
                                + "'run-collected','requirements.v1','DONE',"
                                + "'cand-1',NULL,1,NULL,1)");
            }
            return null;
        });

        List<String> ordered = repository.findUncollectedSucceededRunIds(
                0L, "", 10);

        assertEquals(List.of("run-z-early", "run-a-late"), ordered);
    }

    @Test
    void should_ResumeAfterCursor_WithoutSkippingEarlierLateSubmit_T22() {
        insertSucceededRun("run-early", "WORKBENCH", 100L, 1L);
        insertSucceededRun("run-mid", "WORKBENCH", 200L, 2L);
        insertSucceededRun("run-late", "WORKBENCH", 300L, 3L);
        insertSnapshot("run-early");
        insertSnapshot("run-mid");
        insertSnapshot("run-late");

        List<String> afterMid = repository.findUncollectedSucceededRunIds(
                200L, "run-mid", 10);

        assertEquals(List.of("run-late"), afterMid);
    }

    private void seedStageScaffold() {
        jdbc.execute((java.sql.Connection connection) -> {
            try (java.sql.Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys=OFF");
                statement.execute(
                        "INSERT INTO workbench_stage("
                                + "workbench_id, stage_instance_identifier, "
                                + "definition_identifier, definition_revision, "
                                + "definition_hash, sequence_number, "
                                + "stage_snapshot_json, stage_snapshot_hash, "
                                + "status, conversation_generation) VALUES ("
                                + "'wb-1','stage-a','analysis',1,'" + HASH
                                + "',10,'" + STAGE_JSON + "','" + HASH
                                + "','IN_PROGRESS',0)");
            }
            return null;
        });
    }

    private void insertSucceededRun(
            String runId, String origin, long finishedAt, long assistantId) {
        String originCols;
        if ("WORKBENCH".equals(origin)) {
            originCols = "'WORKBENCH','wb-1:stage-a','wb-1:stage-a'";
        } else {
            originCols = "'CHAT',NULL,NULL";
        }
        jdbc.execute((java.sql.Connection connection) -> {
            try (java.sql.Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys=OFF");
                statement.execute(
                        "INSERT INTO chat_run("
                                + "id, session_id, user_message_id, "
                                + "assistant_message_id, idempotency_key, "
                                + "recall_enabled, run_origin, origin_reference, "
                                + "execution_context_id, status, last_event_seq, "
                                + "exit_code, failure_code, error_message, "
                                + "created_at, started_at, cancel_requested_at, "
                                + "finished_at, updated_at, version) VALUES ("
                                + "'" + runId + "','sess-" + runId + "',1,"
                                + assistantId + ",'idem-" + runId + "',0,"
                                + originCols + ",'SUCCEEDED',0,0,NULL,NULL,"
                                + finishedAt + "," + finishedAt + ",NULL,"
                                + finishedAt + "," + finishedAt + ",0)");
            }
            return null;
        });
    }

    private void insertSnapshot(String runId) {
        jdbc.execute((java.sql.Connection connection) -> {
            try (java.sql.Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys=OFF");
                statement.execute(
                        "INSERT INTO workbench_stage_run_snapshot("
                                + "run_id, workbench_id, stage_instance_identifier, "
                                + "stage_definition_identifier, "
                                + "stage_definition_revision, stage_snapshot_hash, "
                                + "submission_idempotency_key, "
                                + "submission_request_hash, run_mode, "
                                + "repository_scope_hash, workspace_snapshot_id, "
                                + "workspace_snapshot_topology_hash, "
                                + "workspace_snapshot_state_hash, "
                                + "workspace_snapshot_repository_count, "
                                + "capability_bindings_json, "
                                + "capability_snapshot_hash, context_version, "
                                + "context_hash, context_documents_json, "
                                + "prompt_parts_json, prompt_hash, "
                                + "attachments_json, runtime_enforcement_json, "
                                + "created_at) VALUES ("
                                + "'" + runId + "','wb-1','stage-a','analysis',1,'"
                                + HASH + "','sub-" + runId + "','" + HASH
                                + "','DISCUSS_READ_ONLY','" + HASH
                                + "','snap-1','" + HASH + "','" + HASH
                                + "',1,'{}','" + HASH + "',0,'" + HASH
                                + "','[]','[]','" + HASH + "','[]','{}',1)");
            }
            return null;
        });
    }
}
