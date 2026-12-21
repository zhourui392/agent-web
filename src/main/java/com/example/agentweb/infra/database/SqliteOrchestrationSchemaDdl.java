package com.example.agentweb.infra.database;

import java.util.List;

/**
 * Package-private SQLite DDL definitions shared by {@link SqliteOrchestrationMigration}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
final class SqliteOrchestrationSchemaDdl {

    static final String CREATE_PLAN_V2 = """
            CREATE TABLE agent_orchestration_plan_v2 (
                id                     TEXT    PRIMARY KEY,
                parent_run_id          TEXT,
                owner_user_id          TEXT    NOT NULL,
                title                  TEXT    NOT NULL DEFAULT '',
                requirement_text       TEXT    NOT NULL DEFAULT '',
                workspace_root         TEXT,
                target_services_json   TEXT    NOT NULL DEFAULT '[]',
                execution_engine       TEXT    NOT NULL DEFAULT 'LEGACY_MCP'
                                               CHECK (execution_engine IN ('STATE_MACHINE', 'LEGACY_MCP')),
                workflow_state         TEXT,
                hitl_policy            TEXT    NOT NULL DEFAULT 'TIERED'
                                               CHECK (hitl_policy IN ('TIERED', 'AUTO', 'CONSERVATIVE')),
                design_required        INTEGER NOT NULL DEFAULT 0 CHECK (design_required IN (0, 1)),
                lane_id                TEXT,
                client_request_id      TEXT,
                retry_counts_json      TEXT    NOT NULL DEFAULT '{}',
                artifacts_json         TEXT    NOT NULL DEFAULT '[]',
                clarification_json     TEXT,
                conflict_warnings_json TEXT    NOT NULL DEFAULT '[]',
                last_error_code        TEXT,
                last_error_summary     TEXT,
                last_event_seq         INTEGER NOT NULL DEFAULT 0 CHECK (last_event_seq >= 0),
                revision               INTEGER NOT NULL CHECK (revision >= 1),
                summary                TEXT    NOT NULL DEFAULT '',
                approval_mode          TEXT    NOT NULL
                                               CHECK (approval_mode IN ('AUTO_EXECUTE', 'CONFIRM_BEFORE_RUN')),
                approval_status        TEXT    NOT NULL CHECK (approval_status IN (
                                               'NOT_REQUIRED', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED')),
                approval_comment       TEXT,
                steps_json             TEXT    NOT NULL,
                step_checkpoints_json  TEXT,
                version                INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
                created_at             INTEGER NOT NULL,
                updated_at             INTEGER NOT NULL,
                decided_at             INTEGER,
                FOREIGN KEY (parent_run_id) REFERENCES chat_run(id) ON DELETE CASCADE
            )""";

    static final String CREATE_DELEGATION_V2 = """
            CREATE TABLE agent_delegation_v2 (
                id                    TEXT    PRIMARY KEY,
                parent_run_id         TEXT,
                plan_id               TEXT,
                stage_phase           TEXT,
                unit_id               TEXT,
                attempt_no            INTEGER NOT NULL DEFAULT 1 CHECK (attempt_no >= 1),
                lane_id               TEXT,
                verdict_json          TEXT,
                agent_id              TEXT    NOT NULL,
                revision              INTEGER NOT NULL CHECK (revision > 0),
                sequence_no           INTEGER NOT NULL CHECK (sequence_no > 0),
                client_request_id     TEXT,
                resumed_from_id       TEXT,
                plan_step_id          TEXT,
                base_delegation_id    TEXT,
                inspect_delegation_id TEXT,
                scope_policy_json     TEXT,
                scope_violations_json TEXT,
                execution_audit_json  TEXT,
                metadata_json         TEXT,
                task_prompt           TEXT    NOT NULL,
                workspace_mode        TEXT    NOT NULL CHECK (workspace_mode IN ('READ_ONLY', 'ISOLATED_WRITE')),
                status                TEXT    NOT NULL CHECK (status IN (
                                              'PENDING', 'RUNNING', 'SNAPSHOTTING', 'CANCEL_REQUESTED',
                                              'SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED')),
                snapshot_json         TEXT    NOT NULL,
                runtime_handle_json   TEXT,
                resume_id             TEXT,
                output_text           TEXT    NOT NULL DEFAULT '',
                worktree_json         TEXT,
                integration_status    TEXT    NOT NULL DEFAULT 'NONE' CHECK (integration_status IN (
                                              'NONE', 'UNMERGED', 'INTEGRATED', 'CONFLICT', 'DISCARDED')),
                cleanup_status        TEXT    NOT NULL DEFAULT 'NONE' CHECK (cleanup_status IN (
                                              'NONE', 'ACTIVE', 'CLEANED', 'CLEANUP_FAILED')),
                failure_code          TEXT,
                public_error          TEXT,
                version               INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
                created_at            INTEGER NOT NULL,
                started_at            INTEGER,
                finished_at           INTEGER,
                CHECK (parent_run_id IS NOT NULL OR plan_id IS NOT NULL),
                FOREIGN KEY (parent_run_id) REFERENCES chat_run(id) ON DELETE CASCADE,
                FOREIGN KEY (plan_id) REFERENCES agent_orchestration_plan(id) ON DELETE CASCADE
            )""";

    static final String DELEGATION_V2_COLUMNS =
            "id, parent_run_id, plan_id, stage_phase, unit_id, attempt_no, lane_id, verdict_json, "
                    + "agent_id, revision, sequence_no, client_request_id, resumed_from_id, "
                    + "plan_step_id, base_delegation_id, inspect_delegation_id, scope_policy_json, "
                    + "scope_violations_json, execution_audit_json, metadata_json, task_prompt, "
                    + "workspace_mode, status, snapshot_json, runtime_handle_json, resume_id, "
                    + "output_text, worktree_json, integration_status, cleanup_status, "
                    + "failure_code, public_error, version, created_at, started_at, finished_at";

    static final String CREATE_SUB_AGENT_INVOCATION_MIGRATED = """
            CREATE TABLE sub_agent_invocation_migrated (
                id                  TEXT PRIMARY KEY,
                run_id              TEXT NOT NULL,
                agent_id            TEXT NOT NULL,
                revision            INTEGER NOT NULL,
                ordinal             INTEGER NOT NULL CHECK (ordinal >= 0),
                snapshot_json       TEXT NOT NULL,
                status              TEXT NOT NULL,
                runtime_handle_json TEXT,
                output_text         TEXT NOT NULL DEFAULT '',
                failure_code        TEXT,
                public_error        TEXT,
                version             INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
                created_at          INTEGER NOT NULL,
                started_at          INTEGER,
                finished_at         INTEGER,
                UNIQUE (run_id, agent_id),
                UNIQUE (run_id, ordinal),
                FOREIGN KEY (run_id) REFERENCES sub_agent_invocation_batch(run_id) ON DELETE CASCADE,
                CHECK (status IN (
                    'PENDING', 'RUNNING', 'CANCEL_REQUESTED',
                    'SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED'
                ))
            )""";

    static final String SUB_AGENT_INVOCATION_COLUMNS =
            "id, run_id, agent_id, revision, ordinal, snapshot_json, status, "
                    + "runtime_handle_json, output_text, failure_code, public_error, "
                    + "version, created_at, started_at, finished_at";

    static final List<String> SUB_AGENT_INVOCATION_INDEXES = List.of(
            "CREATE INDEX IF NOT EXISTS idx_sub_agent_invocation_run "
                    + "ON sub_agent_invocation(run_id, ordinal)"
    );

    static final List<String> NEW_TABLES = List.of(
            """
            CREATE TABLE IF NOT EXISTS lane_service_profile (
                service_id               TEXT    PRIMARY KEY,
                display_name             TEXT    NOT NULL,
                kind                     TEXT    NOT NULL DEFAULT 'generic',
                repo_path                TEXT    NOT NULL,
                base_branch              TEXT    NOT NULL,
                port_base                INTEGER,
                env_file                 TEXT,
                env_templates_json       TEXT    NOT NULL DEFAULT '{}',
                shell_env_templates_json TEXT    NOT NULL DEFAULT '{}',
                l0_checks_json           TEXT    NOT NULL DEFAULT '[]',
                l1_checks_json           TEXT    NOT NULL DEFAULT '[]',
                l2_checks_json           TEXT    NOT NULL DEFAULT '[]',
                shared_env_key           TEXT,
                enabled                  INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
                created_at               INTEGER NOT NULL,
                updated_at               INTEGER NOT NULL
            )""",
            """
            CREATE TABLE IF NOT EXISTS lane_workspace (
                lane_id              TEXT    PRIMARY KEY,
                plan_id              TEXT    NOT NULL,
                owner_user_id        TEXT    NOT NULL,
                lane_slug            TEXT    NOT NULL,
                slot                 INTEGER NOT NULL CHECK (slot >= 1),
                vibe_tag             TEXT    NOT NULL,
                status               TEXT    NOT NULL CHECK (status IN (
                                             'PROVISIONING', 'ACTIVE', 'INTEGRATING',
                                             'RELEASING', 'RELEASED', 'FAILED_ROLLBACK')),
                allocated_ports_json TEXT    NOT NULL DEFAULT '{}',
                error_message        TEXT,
                version              INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
                created_at           INTEGER NOT NULL,
                updated_at           INTEGER NOT NULL,
                released_at          INTEGER
            )""",
            """
            CREATE TABLE IF NOT EXISTS lane_repo_worktree (
                id               TEXT    PRIMARY KEY,
                lane_id          TEXT    NOT NULL,
                service_id       TEXT    NOT NULL,
                repo_path        TEXT    NOT NULL,
                base_ref         TEXT    NOT NULL,
                base_commit      TEXT    NOT NULL,
                branch_name      TEXT    NOT NULL,
                worktree_path    TEXT    NOT NULL,
                allocated_port   INTEGER,
                env_file_written TEXT,
                env_keys_json    TEXT    NOT NULL DEFAULT '[]',
                created_at       INTEGER NOT NULL,
                UNIQUE (lane_id, service_id),
                FOREIGN KEY (lane_id) REFERENCES lane_workspace(lane_id) ON DELETE CASCADE
            )""",
            """
            CREATE TABLE IF NOT EXISTS orchestration_plan_event (
                plan_id      TEXT    NOT NULL,
                seq          INTEGER NOT NULL CHECK (seq > 0),
                event_type   TEXT    NOT NULL,
                payload_json TEXT    NOT NULL,
                created_at   INTEGER NOT NULL,
                PRIMARY KEY (plan_id, seq),
                FOREIGN KEY (plan_id) REFERENCES agent_orchestration_plan(id) ON DELETE CASCADE
            )""",
            """
            CREATE TABLE IF NOT EXISTS agent_workflow_blueprint (
                blueprint_id    TEXT PRIMARY KEY,
                display_name    TEXT NOT NULL,
                description     TEXT NOT NULL DEFAULT '',
                version         TEXT NOT NULL DEFAULT '1.0',
                default_summary TEXT NOT NULL DEFAULT '',
                steps_json      TEXT NOT NULL,
                created_at      INTEGER NOT NULL,
                updated_at      INTEGER NOT NULL
            )"""
    );

    static final List<String> NEW_TABLE_INDEXES = List.of(
            "CREATE UNIQUE INDEX IF NOT EXISTS uk_lane_active_slot ON lane_workspace(slot) "
                    + "WHERE status IN ('PROVISIONING', 'ACTIVE', 'INTEGRATING', 'RELEASING')",
            "CREATE UNIQUE INDEX IF NOT EXISTS uk_lane_active_tag ON lane_workspace(vibe_tag) "
                    + "WHERE status IN ('PROVISIONING', 'ACTIVE', 'INTEGRATING', 'RELEASING')",
            "CREATE UNIQUE INDEX IF NOT EXISTS uk_lane_active_plan ON lane_workspace(plan_id) "
                    + "WHERE status IN ('PROVISIONING', 'ACTIVE', 'INTEGRATING', 'RELEASING')",
            "CREATE INDEX IF NOT EXISTS idx_plan_event_created "
                    + "ON orchestration_plan_event(created_at DESC)"
    );

    static final List<String> PLAN_V2_INDEXES = List.of(
            "CREATE UNIQUE INDEX IF NOT EXISTS uk_plan_parent_run "
                    + "ON agent_orchestration_plan(parent_run_id) WHERE parent_run_id IS NOT NULL",
            "CREATE UNIQUE INDEX IF NOT EXISTS uk_plan_owner_client_req "
                    + "ON agent_orchestration_plan(owner_user_id, client_request_id) "
                    + "WHERE client_request_id IS NOT NULL",
            "CREATE INDEX IF NOT EXISTS idx_plan_owner_state "
                    + "ON agent_orchestration_plan(owner_user_id, execution_engine, workflow_state, updated_at DESC)"
    );

    static final List<String> DELEGATION_V2_INDEXES = List.of(
            "DROP INDEX IF EXISTS uk_agent_delegation_req",
            "CREATE UNIQUE INDEX IF NOT EXISTS uk_del_parent_seq "
                    + "ON agent_delegation(parent_run_id, sequence_no) WHERE parent_run_id IS NOT NULL",
            "CREATE UNIQUE INDEX IF NOT EXISTS uk_del_plan_seq "
                    + "ON agent_delegation(plan_id, sequence_no) WHERE plan_id IS NOT NULL",
            "CREATE UNIQUE INDEX IF NOT EXISTS uk_del_plan_req "
                    + "ON agent_delegation(plan_id, client_request_id) "
                    + "WHERE plan_id IS NOT NULL AND client_request_id IS NOT NULL",
            "CREATE UNIQUE INDEX IF NOT EXISTS uk_del_parent_req "
                    + "ON agent_delegation(parent_run_id, client_request_id) "
                    + "WHERE parent_run_id IS NOT NULL AND client_request_id IS NOT NULL",
            "CREATE INDEX IF NOT EXISTS idx_agent_delegation_parent_status "
                    + "ON agent_delegation(parent_run_id, status)",
            "CREATE INDEX IF NOT EXISTS idx_agent_delegation_created "
                    + "ON agent_delegation(created_at DESC)",
            "CREATE INDEX IF NOT EXISTS idx_del_plan_phase "
                    + "ON agent_delegation(plan_id, stage_phase, unit_id)"
    );

    private SqliteOrchestrationSchemaDdl() {
    }
}
