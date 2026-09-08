package com.example.agentweb.infra.workbench;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 托管交付表存在性与唯一约束。
 *
 * @author alex
 * @since 2026-09-08
 */
class SqliteWorkbenchDeliveryConstraintTest {

    @TempDir
    Path tempDirectory;

    @Test
    void should_CreateDeliveryTablesAndEnforceCandidateUniqueHash() throws Exception {
        JdbcTemplate jdbc = WorkbenchPersistenceFixtures.initializedJdbc(
                tempDirectory.resolve("delivery-constraints.db"));

        for (String table : List.of(
                "workbench_context",
                "workbench_context_candidate",
                "workbench_context_revision",
                "workbench_stage_handoff",
                "workbench_stage_run_input",
                "workbench_delivery_collection",
                "workbench_delivery_revision_receipt",
                "workbench_delivery_collection_cursor")) {
            assertEquals(1, tableCount(jdbc, table), table);
        }

        String tableSql = jdbc.queryForObject(
                "SELECT sql FROM sqlite_master WHERE type='table' "
                        + "AND name='workbench_context_candidate'",
                String.class);
        assertNotNull(tableSql);
        assertTrue(tableSql.contains("UNIQUE (source_run_id, contract_id, content_hash)"));

        AtomicReference<SQLException> duplicate = new AtomicReference<SQLException>();
        jdbc.execute((java.sql.Connection connection) -> {
            try (java.sql.Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys=OFF");
                statement.execute(
                        "INSERT INTO workbench_context_candidate("
                                + "candidate_id, workbench_id, artifact_id, source_kind, "
                                + "source_stage_instance_identifier, source_run_id, "
                                + "contract_id, title, summary, canonical_json, "
                                + "markdown_projection, markdown_template_version, "
                                + "content_hash, status, version, created_at) VALUES ("
                                + "'cand-1','wb-1','art-1','MANAGED_ARTIFACT','stage-a',"
                                + "'run-1','requirements.v1','t','s','{}','#',"
                                + "'managed-markdown@1',"
                                + "'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',"
                                + "'DRAFT',0,1)");
                try {
                    statement.execute(
                            "INSERT INTO workbench_context_candidate("
                                    + "candidate_id, workbench_id, artifact_id, source_kind, "
                                    + "source_stage_instance_identifier, source_run_id, "
                                    + "contract_id, title, summary, canonical_json, "
                                    + "markdown_projection, markdown_template_version, "
                                    + "content_hash, status, version, created_at) VALUES ("
                                    + "'cand-2','wb-1','art-1','MANAGED_ARTIFACT','stage-a',"
                                    + "'run-1','requirements.v1','t','s','{}','#',"
                                    + "'managed-markdown@1',"
                                    + "'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',"
                                    + "'DRAFT',0,2)");
                } catch (SQLException ex) {
                    duplicate.set(ex);
                }
            }
            return null;
        });
        assertNotNull(duplicate.get());
        assertTrue(duplicate.get().getMessage().toLowerCase().contains("unique")
                || duplicate.get().getMessage().contains("CONSTRAINT"));
    }

    @Test
    void should_EnforceHandoffUniques_ForIdempotencyAndTargetGeneration_T9()
            throws Exception {
        JdbcTemplate jdbc = WorkbenchPersistenceFixtures.initializedJdbc(
                tempDirectory.resolve("handoff-constraints.db"));

        String tableSql = jdbc.queryForObject(
                "SELECT sql FROM sqlite_master WHERE type='table' "
                        + "AND name='workbench_stage_handoff'",
                String.class);
        assertNotNull(tableSql);
        assertTrue(tableSql.contains("UNIQUE (workbench_id, idempotency_key)"));
        assertTrue(tableSql.contains("UNIQUE (target_run_id)"));
        assertTrue(tableSql.contains(
                "UNIQUE (workbench_id, target_stage_instance_identifier"));

        AtomicReference<SQLException> duplicateGeneration =
                new AtomicReference<SQLException>();
        AtomicReference<SQLException> duplicateIdempotency =
                new AtomicReference<SQLException>();
        jdbc.execute((java.sql.Connection connection) -> {
            try (java.sql.Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys=OFF");
                statement.execute(
                        "INSERT INTO workbench_stage_handoff("
                                + "handoff_id, workbench_id, artifact_id, "
                                + "artifact_revision, content_hash, "
                                + "target_stage_instance_identifier, "
                                + "target_conversation_generation, "
                                + "request_fingerprint, idempotency_key, "
                                + "target_run_id, confirmed_by_owner_id, "
                                + "confirmed_by_owner_name, submitted_at, "
                                + "status, failure_code, version) VALUES ("
                                + "'h1','wb-1','art-1',1,"
                                + "'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',"
                                + "'stage-design',1,"
                                + "'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',"
                                + "'idem-a','run-1','o1','Alex',1,'SUBMITTED',NULL,0)");
                try {
                    statement.execute(
                            "INSERT INTO workbench_stage_handoff("
                                    + "handoff_id, workbench_id, artifact_id, "
                                    + "artifact_revision, content_hash, "
                                    + "target_stage_instance_identifier, "
                                    + "target_conversation_generation, "
                                    + "request_fingerprint, idempotency_key, "
                                    + "target_run_id, confirmed_by_owner_id, "
                                    + "confirmed_by_owner_name, submitted_at, "
                                    + "status, failure_code, version) VALUES ("
                                    + "'h2','wb-1','art-1',1,"
                                    + "'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',"
                                    + "'stage-design',1,"
                                    + "'cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc',"
                                    + "'idem-b','run-2','o1','Alex',2,'SUBMITTED',NULL,0)");
                } catch (SQLException ex) {
                    duplicateGeneration.set(ex);
                }
                try {
                    statement.execute(
                            "INSERT INTO workbench_stage_handoff("
                                    + "handoff_id, workbench_id, artifact_id, "
                                    + "artifact_revision, content_hash, "
                                    + "target_stage_instance_identifier, "
                                    + "target_conversation_generation, "
                                    + "request_fingerprint, idempotency_key, "
                                    + "target_run_id, confirmed_by_owner_id, "
                                    + "confirmed_by_owner_name, submitted_at, "
                                    + "status, failure_code, version) VALUES ("
                                    + "'h3','wb-1','art-1',1,"
                                    + "'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',"
                                    + "'stage-design',2,"
                                    + "'dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd',"
                                    + "'idem-a','run-3','o1','Alex',3,'SUBMITTED',NULL,0)");
                } catch (SQLException ex) {
                    duplicateIdempotency.set(ex);
                }
            }
            return null;
        });
        assertNotNull(duplicateGeneration.get());
        assertNotNull(duplicateIdempotency.get());
        assertTrue(duplicateGeneration.get().getMessage().toLowerCase()
                .contains("unique")
                || duplicateGeneration.get().getMessage().contains("CONSTRAINT"));
        assertTrue(duplicateIdempotency.get().getMessage().toLowerCase()
                .contains("unique")
                || duplicateIdempotency.get().getMessage().contains("CONSTRAINT"));
    }

    private int tableCount(JdbcTemplate jdbc, String table) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name=?",
                Integer.class, table);
        return count == null ? 0 : count.intValue();
    }
}
