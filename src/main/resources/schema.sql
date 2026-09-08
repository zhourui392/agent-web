CREATE TABLE IF NOT EXISTS chat_session (
    id               TEXT PRIMARY KEY,
    agent_type       TEXT    NOT NULL,
    working_dir      TEXT    NOT NULL,
    created_at       TEXT    NOT NULL,
    resume_id        TEXT,
    share_token      TEXT,
    env              TEXT,
    feedback_rating  TEXT,
    feedback_comment TEXT,
    feedback_at      TEXT,
    last_message_at  INTEGER,
    client_ip        TEXT,
    session_kind     TEXT    NOT NULL DEFAULT 'CHAT',
    context_id       TEXT,
    retired_at       TEXT,
    CHECK ((session_kind = 'CHAT' AND context_id IS NULL AND retired_at IS NULL)
        OR (session_kind = 'WORKBENCH_STAGE'
            AND context_id IS NOT NULL AND length(trim(context_id)) > 0)),
    CHECK (retired_at IS NULL OR retired_at >= created_at)
);

CREATE TABLE IF NOT EXISTS chat_message (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id  TEXT    NOT NULL,
    role        TEXT    NOT NULL,
    content     TEXT    NOT NULL,
    timestamp   TEXT    NOT NULL,
    FOREIGN KEY (session_id) REFERENCES chat_session(id)
);

CREATE INDEX IF NOT EXISTS idx_chat_message_session_id ON chat_message(session_id);

-- 一次聊天执行的独立生命周期。recall_enabled 是提交时快照，后台线程不再信任浏览器状态。
CREATE TABLE IF NOT EXISTS chat_run (
    id                    TEXT PRIMARY KEY,
    session_id            TEXT    NOT NULL,
    user_message_id       INTEGER NOT NULL,
    assistant_message_id  INTEGER,
    idempotency_key       TEXT    NOT NULL,
    recall_enabled        INTEGER NOT NULL DEFAULT 1,
    run_origin            TEXT    NOT NULL DEFAULT 'CHAT',
    origin_reference      TEXT,
    execution_context_id  TEXT,
    status                TEXT    NOT NULL,
    last_event_seq        INTEGER NOT NULL DEFAULT 0,
    exit_code             INTEGER,
    failure_code          TEXT,
    error_message         TEXT,
    created_at            INTEGER NOT NULL,
    started_at            INTEGER,
    cancel_requested_at   INTEGER,
    finished_at           INTEGER,
    updated_at            INTEGER NOT NULL,
    version               INTEGER NOT NULL DEFAULT 0,
    UNIQUE (session_id, idempotency_key),
    UNIQUE (assistant_message_id),
    CHECK (recall_enabled IN (0, 1)),
    CHECK ((run_origin = 'CHAT' AND origin_reference IS NULL
            AND execution_context_id IS NULL)
        OR (run_origin = 'WORKBENCH' AND origin_reference IS NOT NULL
            AND execution_context_id IS NOT NULL)),
    CHECK (last_event_seq >= 0),
    CHECK (status IN (
        'PENDING', 'RUNNING', 'CANCEL_REQUESTED',
        'SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED'
    ))
);

CREATE INDEX IF NOT EXISTS idx_chat_run_session_created
    ON chat_run(session_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_chat_run_status_updated
    ON chat_run(status, updated_at);
CREATE UNIQUE INDEX IF NOT EXISTS uk_chat_run_active_session
    ON chat_run(session_id)
    WHERE status IN ('PENDING', 'RUNNING', 'CANCEL_REQUESTED');

-- ChatRun 与公共 Runtime Handle 的稳定绑定，供停止与重启恢复对账。
CREATE TABLE IF NOT EXISTS chat_run_runtime_handle (
    run_id        TEXT PRIMARY KEY,
    execution_id  TEXT NOT NULL UNIQUE,
    handle_id     TEXT NOT NULL UNIQUE,
    bound_at      INTEGER NOT NULL,
    CHECK (run_id = execution_id),
    FOREIGN KEY (run_id) REFERENCES chat_run(id) ON DELETE CASCADE
);

-- Run 提交时冻结的非秘密 RuntimeSelection；Profile 后续修改不重解析该行。
CREATE TABLE IF NOT EXISTS chat_run_runtime_selection (
    run_id               TEXT PRIMARY KEY,
    profile_id           TEXT,
    agent_type           TEXT NOT NULL,
    endpoint             TEXT,
    model                TEXT,
    reasoning_effort     TEXT,
    runtime_environment  TEXT,
    version_policy       TEXT NOT NULL,
    version_value        TEXT,
    FOREIGN KEY (run_id) REFERENCES chat_run(id) ON DELETE CASCADE
);

-- NATIVE 诊断状态按成功 ChatRun 的消息边界追加，不能用 session 级可变 latest 行。
CREATE TABLE IF NOT EXISTS native_diagnosis_checkpoint (
    run_id                   TEXT PRIMARY KEY,
    session_id               TEXT    NOT NULL,
    user_message_id          INTEGER NOT NULL,
    assistant_message_id     INTEGER NOT NULL,
    state_snapshot           TEXT    NOT NULL,
    snapshot_schema_version  TEXT,
    input_tokens             INTEGER NOT NULL DEFAULT 0,
    output_tokens            INTEGER NOT NULL DEFAULT 0,
    cache_read_input_tokens  INTEGER NOT NULL DEFAULT 0,
    created_at               INTEGER NOT NULL,
    UNIQUE (assistant_message_id),
    CHECK (input_tokens >= 0),
    CHECK (output_tokens >= 0),
    CHECK (cache_read_input_tokens >= 0)
);

CREATE INDEX IF NOT EXISTS idx_native_checkpoint_session_boundary
    ON native_diagnosis_checkpoint(session_id, assistant_message_id DESC);

-- 浏览器可见的 append-only 流投影，cursor 仅在单个 run 内有意义。
CREATE TABLE IF NOT EXISTS chat_run_event (
    run_id       TEXT    NOT NULL,
    seq          INTEGER NOT NULL,
    event_type   TEXT    NOT NULL,
    payload      TEXT    NOT NULL,
    payload_size INTEGER NOT NULL,
    created_at   INTEGER NOT NULL,
    PRIMARY KEY (run_id, seq),
    CHECK (seq > 0),
    CHECK (payload_size >= 0)
);

CREATE INDEX IF NOT EXISTS idx_chat_run_event_created
    ON chat_run_event(created_at);

-- 对话工具调用旁路结构化投影。原 chat_message.content 与 SSE 仍是聊天展示事实源。
CREATE TABLE IF NOT EXISTS chat_tool_invocation (
    id                    INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id            TEXT    NOT NULL,
    run_id                TEXT,
    assistant_message_id  INTEGER,
    provider              TEXT    NOT NULL,
    provider_call_id      TEXT,
    invocation_index      INTEGER NOT NULL,
    invocation_kind       TEXT    NOT NULL,
    tool_name             TEXT,
    skill_name            TEXT,
    trigger_source        TEXT    NOT NULL,
    input_json            TEXT,
    output_text           TEXT,
    status                TEXT    NOT NULL,
    is_error              INTEGER NOT NULL DEFAULT 0,
    exit_code             INTEGER,
    provider_item_type    TEXT,
    provider_status       TEXT,
    input_truncated       INTEGER NOT NULL DEFAULT 0,
    output_truncated      INTEGER NOT NULL DEFAULT 0,
    output_original_size  INTEGER,
    started_at            INTEGER,
    completed_at          INTEGER,
    created_at            INTEGER NOT NULL,
    updated_at            INTEGER NOT NULL,
    source                TEXT    NOT NULL,
    source_message_id     INTEGER,
    migration_confidence  TEXT,
    CHECK (provider IN ('CLAUDE', 'CODEX', 'NATIVE')),
    CHECK (invocation_kind IN ('TOOL_USE', 'COMMAND_EXECUTION', 'SKILL')),
    CHECK ((invocation_kind = 'TOOL_USE' AND tool_name IS NOT NULL AND skill_name IS NULL)
        OR (invocation_kind = 'COMMAND_EXECUTION' AND tool_name IS NULL AND skill_name IS NULL)
        OR (invocation_kind = 'SKILL' AND tool_name = 'Skill')),
    CHECK (trigger_source IN ('AGENT', 'USER_SLASH')),
    CHECK (status IN ('STARTED', 'SUCCEEDED', 'FAILED', 'INCOMPLETE', 'UNKNOWN')),
    CHECK (source IN ('LIVE', 'HISTORY_MIGRATION')),
    CHECK (migration_confidence IS NULL OR migration_confidence IN ('HIGH', 'MEDIUM', 'LOW')),
    CHECK (is_error IN (0, 1)),
    CHECK (input_truncated IN (0, 1)),
    CHECK (output_truncated IN (0, 1))
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_chat_tool_invocation_provider_call
    ON chat_tool_invocation(session_id, source_message_id, provider_call_id)
    WHERE source_message_id IS NOT NULL AND provider_call_id IS NOT NULL AND provider_call_id <> '';
CREATE UNIQUE INDEX IF NOT EXISTS uk_chat_tool_invocation_live_provider_call
    ON chat_tool_invocation(run_id, provider_call_id)
    WHERE run_id IS NOT NULL AND provider_call_id IS NOT NULL AND provider_call_id <> '';
CREATE UNIQUE INDEX IF NOT EXISTS uk_chat_tool_invocation_message_index
    ON chat_tool_invocation(session_id, source_message_id, invocation_index, trigger_source)
    WHERE source_message_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_chat_tool_invocation_live_index
    ON chat_tool_invocation(run_id, invocation_index, trigger_source)
    WHERE run_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_session
    ON chat_tool_invocation(session_id, created_at);
CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_run
    ON chat_tool_invocation(run_id, invocation_index);
CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_message
    ON chat_tool_invocation(assistant_message_id);
CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_tool
    ON chat_tool_invocation(tool_name, created_at);
CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_skill
    ON chat_tool_invocation(skill_name, created_at) WHERE skill_name IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_started
    ON chat_tool_invocation(started_at);
CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_source_started
    ON chat_tool_invocation(source, started_at);
CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_kind_started
    ON chat_tool_invocation(invocation_kind, started_at);
CREATE INDEX IF NOT EXISTS idx_chat_tool_invocation_status_started
    ON chat_tool_invocation(status, started_at);

CREATE TABLE IF NOT EXISTS chat_tool_invocation_migration_state (
    migration_name        TEXT PRIMARY KEY,
    last_message_id       INTEGER NOT NULL,
    scanned_messages      INTEGER NOT NULL,
    inserted_invocations  INTEGER NOT NULL,
    parse_failures        INTEGER NOT NULL,
    replayed_results      INTEGER NOT NULL,
    updated_at            INTEGER NOT NULL
);

-- /recall 命中明细, 1:1 挂在 assistant 消息上 (key=chat_message.id), 供刷新/重开历史时回放召回卡片
CREATE TABLE IF NOT EXISTS chat_message_recall (
    message_id    INTEGER PRIMARY KEY,
    payload_json  TEXT    NOT NULL
);

-- share_token index is created after migration in SqliteInitializer

CREATE TABLE IF NOT EXISTS scheduled_task (
    id              TEXT PRIMARY KEY,
    name            TEXT    NOT NULL,
    cron_expr       TEXT    NOT NULL,
    prompt          TEXT    NOT NULL,
    working_dir     TEXT    NOT NULL,
    enabled         INTEGER NOT NULL DEFAULT 1,
    created_at      TEXT    NOT NULL,
    updated_at      TEXT    NOT NULL,
    last_run_at     TEXT,
    last_session_id TEXT
);

CREATE TABLE IF NOT EXISTS chat_rag_chunk (
    id                 TEXT PRIMARY KEY,
    source_session_id  TEXT    NOT NULL,
    source_msg_range   TEXT,
    title              TEXT    NOT NULL,
    trigger_signals    TEXT,
    context            TEXT,
    process            TEXT,
    conclusion         TEXT,
    ttl_category       TEXT    NOT NULL,
    score              REAL    NOT NULL,
    created_at         INTEGER NOT NULL,
    expires_at         INTEGER,
    archived_at        INTEGER,
    agent_type         TEXT    NOT NULL,
    embedding_model    TEXT    NOT NULL,
    embedding          BLOB    NOT NULL,
    source_type        TEXT    NOT NULL DEFAULT 'CHAT',
    tier               TEXT    NOT NULL DEFAULT 'EXPLORATORY',
    env                TEXT    NOT NULL DEFAULT 'unknown'
);

CREATE INDEX IF NOT EXISTS idx_chat_rag_chunk_session  ON chat_rag_chunk(source_session_id);
CREATE INDEX IF NOT EXISTS idx_chat_rag_chunk_expires  ON chat_rag_chunk(expires_at);
CREATE INDEX IF NOT EXISTS idx_chat_rag_chunk_archived ON chat_rag_chunk(archived_at);
-- 注意: idx_chat_rag_chunk_source(source_type, tier) 不在此处建.
-- source_type/tier/env 三列对老库需经 SqliteInitializer 的 ALTER 迁移才存在,
-- 若在 schema.sql 建索引会跑在迁移之前, 老库上 "no such column: source_type" 启动失败.
-- 该索引统一由 SqliteInitializer 在加列迁移之后幂等创建.

CREATE TABLE IF NOT EXISTS chat_session_rag_state (
    session_id              TEXT PRIMARY KEY,
    last_refined_at         INTEGER NOT NULL,
    last_message_at_seen    INTEGER NOT NULL,
    last_chunk_id           TEXT,
    last_error              TEXT,
    retry_count             INTEGER NOT NULL DEFAULT 0
);

-- below-threshold(评分 < score-threshold) 被丢弃的会话留痕, 供管理台"已丢弃(低分)"展示与阈值校准.
-- 不进 chat_rag_chunk: 无 embedding 不参与召回, 独立表干净隔离, 不污染召回全表扫描.
-- 注意: 注释内不能出现分号, SqliteInitializer 按分号切分语句.
CREATE TABLE IF NOT EXISTS chat_rag_discarded (
    id                 TEXT PRIMARY KEY,
    source_type        TEXT    NOT NULL DEFAULT 'CHAT',   -- CHAT | DIAGNOSE
    source_session_id  TEXT    NOT NULL,
    title              TEXT    NOT NULL,
    conclusion         TEXT,
    ttl_category       TEXT,                              -- LLM 仍会分类, 可空兜底
    score              REAL    NOT NULL,
    threshold          REAL    NOT NULL,                  -- 丢弃时的阈值, 供校准对照
    agent_type         TEXT,
    env                TEXT,
    created_at         INTEGER NOT NULL,                  -- epoch millis
    reason             TEXT    NOT NULL DEFAULT 'score below threshold'
);
CREATE INDEX IF NOT EXISTS idx_chat_rag_discarded_created ON chat_rag_discarded(created_at);

-- Chat RAG recall observability projection: one attempt per user message plus scored hit snapshots.
CREATE TABLE IF NOT EXISTS chat_recall_attempt (
    id                    TEXT PRIMARY KEY,
    session_id             TEXT    NOT NULL,
    user_message_id        INTEGER NOT NULL,
    assistant_message_id   INTEGER,
    query                  TEXT    NOT NULL,
    recall_enabled         INTEGER NOT NULL,
    env                    TEXT,
    status                 TEXT    NOT NULL,
    skip_reason            TEXT,
    hit_count              INTEGER NOT NULL DEFAULT 0,
    top_k                  INTEGER,
    active_count           INTEGER,
    filtered_count         INTEGER,
    below_vector_floor     INTEGER,
    bad_vector_count       INTEGER,
    ranked_count           INTEGER,
    top_vector_score       REAL,
    top_final_score        REAL,
    params_json            TEXT,
    embedding_model        TEXT,
    embedding_dimension    INTEGER,
    latency_ms             INTEGER,
    error_type             TEXT,
    error_message          TEXT,
    created_at             INTEGER NOT NULL,
    updated_at             INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_chat_recall_attempt_session
    ON chat_recall_attempt(session_id, created_at);
CREATE INDEX IF NOT EXISTS idx_chat_recall_attempt_status
    ON chat_recall_attempt(status, created_at);
CREATE INDEX IF NOT EXISTS idx_chat_recall_attempt_created
    ON chat_recall_attempt(created_at);
CREATE UNIQUE INDEX IF NOT EXISTS uk_chat_recall_attempt_user_msg
    ON chat_recall_attempt(user_message_id);
CREATE INDEX IF NOT EXISTS idx_chat_recall_attempt_model
    ON chat_recall_attempt(embedding_model, created_at);

CREATE TABLE IF NOT EXISTS chat_recall_hit (
    attempt_id        TEXT    NOT NULL,
    rank_no           INTEGER NOT NULL,
    chunk_id          TEXT    NOT NULL,
    source_session_id TEXT,
    source_msg_range  TEXT,
    title             TEXT,
    conclusion        TEXT,
    final_score       REAL,
    vector_score      REAL,
    signal_score      REAL,
    time_score        REAL,
    embedding_model   TEXT,
    source_type       TEXT,
    tier              TEXT,
    env               TEXT,
    chunk_score       REAL,
    chunk_created_at  INTEGER,
    created_at        INTEGER NOT NULL,
    PRIMARY KEY (attempt_id, rank_no)
);
CREATE INDEX IF NOT EXISTS idx_chat_recall_hit_chunk
    ON chat_recall_hit(chunk_id);

-- 每用户 git 配置: 提交身份 + push 凭证. 无登录上下文的系统任务走机器默认 git.
-- cred_password_enc 为 AES-256-GCM 密文(含 iv), 绝不存明文. 注释内不能出现分号(按分号切分语句).
CREATE TABLE IF NOT EXISTS user_git_config (
    user_id           TEXT PRIMARY KEY,
    git_name          TEXT,
    git_email         TEXT,
    cred_username     TEXT,
    cred_password_enc TEXT,
    updated_at        INTEGER
);

-- 登录账户: 密码只保存 BCrypt 哈希，不保存明文.
CREATE TABLE IF NOT EXISTS user_account (
    id            TEXT PRIMARY KEY,
    username      TEXT    NOT NULL UNIQUE COLLATE NOCASE,
    password_hash TEXT    NOT NULL,
    role          TEXT    NOT NULL,
    enabled       INTEGER NOT NULL DEFAULT 1,
    created_at    INTEGER NOT NULL,
    updated_at    INTEGER NOT NULL
);

-- 初始管理员只在不存在时创建，重启不会重置已有密码.
INSERT OR IGNORE INTO user_account
    (id, username, password_hash, role, enabled, created_at, updated_at)
VALUES
    ('admin', 'admin', '$2b$12$DKOR1h0GGLppD.lpcl94N.TqktMUO3Bmh19O.moh9qhPzY/..ZdR.',
     'ADMIN', 1, CAST(strftime('%s', 'now') AS INTEGER) * 1000,
     CAST(strftime('%s', 'now') AS INTEGER) * 1000);

-- 本地登录会话: 用户名密码校验通过后创建.
-- session_id 由 ManualSession.create 用 SecureRandom 生成 base64url(32 字节熵).
-- 过期由 expires_at 控制, 后台 tick 用 deleteExpiredBefore 清理.
CREATE TABLE IF NOT EXISTS manual_session (
    session_id  TEXT PRIMARY KEY,
    user_id     TEXT    NOT NULL,
    user_name   TEXT    NOT NULL,
    created_at  INTEGER NOT NULL,
    expires_at  INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_manual_session_expires ON manual_session(expires_at);

-- 运行时可变配置 key-value(管理后台可改、免重启热生效)。当前承载对话默认模型与工作空间配置,
-- yml 仅作未落库时的种子。value 统一存字符串；复合配置使用单个 JSON 文档保证原子更新。
CREATE TABLE IF NOT EXISTS app_setting (
    setting_key   TEXT PRIMARY KEY,
    setting_value TEXT    NOT NULL,
    updated_at    INTEGER NOT NULL
);

-- 公共 Workspace Snapshot 是不可变观察事实；父行保存领域 Hash 与子项数量，恢复时拒绝半截聚合。
CREATE TABLE IF NOT EXISTS workspace_snapshot (
    snapshot_id            TEXT    PRIMARY KEY,
    purpose                TEXT    NOT NULL,
    workspace_root         TEXT    NOT NULL,
    primary_repository_key TEXT    NOT NULL,
    topology_hash          TEXT    NOT NULL,
    clean                  INTEGER NOT NULL,
    state_hash             TEXT    NOT NULL,
    capture_started_at     INTEGER NOT NULL,
    captured_at            INTEGER NOT NULL,
    repository_count       INTEGER NOT NULL,
    anomaly_count          INTEGER NOT NULL,
    CHECK (length(snapshot_id) BETWEEN 1 AND 128),
    CHECK (length(purpose) BETWEEN 1 AND 64
        AND purpose GLOB '[A-Z]*' AND purpose NOT GLOB '*[^A-Z0-9_]*'),
    CHECK (length(workspace_root) BETWEEN 1 AND 4096),
    CHECK (length(primary_repository_key) BETWEEN 1 AND 512),
    CHECK (length(topology_hash) = 64
        AND topology_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (clean IN (0, 1)),
    CHECK (length(state_hash) = 64
        AND state_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (captured_at >= capture_started_at),
    CHECK (repository_count >= 1),
    CHECK (anomaly_count >= 0)
);

CREATE TABLE IF NOT EXISTS workspace_snapshot_repository (
    snapshot_id         TEXT    NOT NULL,
    repository_key      TEXT    NOT NULL,
    repository_order    INTEGER NOT NULL,
    repository_root     TEXT    NOT NULL,
    branch              TEXT    NOT NULL,
    git_head            TEXT    NOT NULL,
    clean               INTEGER NOT NULL,
    diff_hash           TEXT    NOT NULL,
    captured_at         INTEGER NOT NULL,
    primary_repository  INTEGER NOT NULL,
    changed_file_count  INTEGER NOT NULL,
    PRIMARY KEY(snapshot_id, repository_key),
    UNIQUE(snapshot_id, repository_order),
    FOREIGN KEY(snapshot_id) REFERENCES workspace_snapshot(snapshot_id) ON DELETE CASCADE,
    CHECK (length(repository_key) BETWEEN 1 AND 512),
    CHECK (repository_order >= 0),
    CHECK (length(repository_root) BETWEEN 1 AND 4096),
    CHECK (length(branch) BETWEEN 1 AND 512),
    CHECK (length(git_head) IN (40, 64)
        AND git_head NOT GLOB '*[^0-9a-f]*'),
    CHECK (clean IN (0, 1)),
    CHECK (length(diff_hash) = 64
        AND diff_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (primary_repository IN (0, 1)),
    CHECK (changed_file_count >= 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_workspace_snapshot_one_primary
    ON workspace_snapshot_repository(snapshot_id) WHERE primary_repository = 1;

CREATE TABLE IF NOT EXISTS workspace_snapshot_changed_file (
    snapshot_id       TEXT    NOT NULL,
    repository_key    TEXT    NOT NULL,
    file_path         TEXT    NOT NULL,
    file_order        INTEGER NOT NULL,
    status            TEXT    NOT NULL,
    state_fingerprint TEXT    NOT NULL,
    sensitive         INTEGER NOT NULL,
    PRIMARY KEY(snapshot_id, repository_key, file_path),
    UNIQUE(snapshot_id, repository_key, file_order),
    FOREIGN KEY(snapshot_id, repository_key)
        REFERENCES workspace_snapshot_repository(snapshot_id, repository_key)
        ON DELETE CASCADE,
    CHECK (length(file_path) BETWEEN 1 AND 4096),
    CHECK (file_order >= 0),
    CHECK (length(status) BETWEEN 1 AND 64),
    CHECK (length(state_fingerprint) = 64
        AND state_fingerprint NOT GLOB '*[^0-9a-f]*'),
    CHECK (sensitive IN (0, 1))
);

CREATE TABLE IF NOT EXISTS workspace_snapshot_anomaly (
    snapshot_id    TEXT    NOT NULL,
    anomaly_order  INTEGER NOT NULL,
    kind           TEXT    NOT NULL,
    repository_key TEXT,
    detail         TEXT    NOT NULL,
    PRIMARY KEY(snapshot_id, anomaly_order),
    FOREIGN KEY(snapshot_id) REFERENCES workspace_snapshot(snapshot_id) ON DELETE CASCADE,
    FOREIGN KEY(snapshot_id, repository_key)
        REFERENCES workspace_snapshot_repository(snapshot_id, repository_key)
        ON DELETE CASCADE,
    CHECK (anomaly_order >= 0),
    CHECK (kind IN ('CAPTURE_FAILED', 'OUTPUT_TRUNCATED', 'PATH_OUT_OF_BOUNDS',
        'SECONDARY_VERIFY_MISMATCH', 'CHANGED_FILES_LIMIT_EXCEEDED', 'OTHER')),
    CHECK (repository_key IS NULL OR length(repository_key) BETWEEN 1 AND 512),
    CHECK (length(detail) BETWEEN 1 AND 2048)
);

CREATE INDEX IF NOT EXISTS idx_workspace_snapshot_purpose_captured
    ON workspace_snapshot(purpose, captured_at);
CREATE INDEX IF NOT EXISTS idx_workspace_snapshot_anomaly_kind
    ON workspace_snapshot_anomaly(kind, snapshot_id);

-- Local Development Workbench 写模型。Workbench 是状态唯一来源；归档只读保留，不提供物理删除端口。
CREATE TABLE IF NOT EXISTS workbench_capability_source_configuration (
    singleton_id               INTEGER PRIMARY KEY CHECK(singleton_id = 1),
    command_directories_json   TEXT    NOT NULL,
    skill_directories_json     TEXT    NOT NULL,
    mcp_configuration_json     TEXT    NOT NULL,
    configuration_hash         TEXT    NOT NULL,
    updated_by_id              TEXT    NOT NULL,
    updated_by_name            TEXT    NOT NULL,
    updated_at                 INTEGER NOT NULL,
    version                    INTEGER NOT NULL CHECK(version >= 1),
    CHECK (length(configuration_hash) = 64
        AND configuration_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench_command_definition_revision (
    command_identifier TEXT    NOT NULL,
    command_version    TEXT    NOT NULL,
    definition_json    TEXT    NOT NULL,
    content_hash       TEXT    NOT NULL,
    payload_hash       TEXT    NOT NULL,
    created_at         INTEGER NOT NULL,
    PRIMARY KEY(command_identifier, command_version),
    CHECK (length(content_hash) = 64 AND content_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(payload_hash) = 64 AND payload_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench_skill_package_revision (
    skill_identifier TEXT    NOT NULL,
    skill_version    TEXT    NOT NULL,
    manifest_json    TEXT    NOT NULL,
    manifest_hash    TEXT    NOT NULL,
    package_hash     TEXT    NOT NULL,
    artifact_key     TEXT    NOT NULL,
    artifact_size    INTEGER NOT NULL CHECK(artifact_size > 0),
    created_at       INTEGER NOT NULL,
    PRIMARY KEY(skill_identifier, skill_version),
    UNIQUE(artifact_key),
    CHECK (length(manifest_hash) = 64 AND manifest_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(package_hash) = 64 AND package_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench_mcp_server_definition_revision (
    server_identifier TEXT    NOT NULL,
    server_version    TEXT    NOT NULL,
    definition_json   TEXT    NOT NULL,
    definition_hash   TEXT    NOT NULL,
    payload_hash      TEXT    NOT NULL,
    created_at        INTEGER NOT NULL,
    PRIMARY KEY(server_identifier, server_version),
    CHECK (length(definition_hash) = 64
        AND definition_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(payload_hash) = 64 AND payload_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench_stage_catalog (
    singleton_id    INTEGER PRIMARY KEY CHECK(singleton_id = 1),
    catalog_version INTEGER NOT NULL CHECK(catalog_version >= 1),
    updated_at      INTEGER
);

CREATE TABLE IF NOT EXISTS workbench_stage_definition (
    definition_identifier      TEXT    PRIMARY KEY,
    current_published_revision INTEGER,
    disabled                   INTEGER NOT NULL CHECK(disabled IN (0, 1)),
    created_by_id              TEXT    NOT NULL,
    created_by_name            TEXT    NOT NULL,
    created_at                 INTEGER NOT NULL,
    updated_by_id              TEXT    NOT NULL,
    updated_by_name            TEXT    NOT NULL,
    updated_at                 INTEGER NOT NULL,
    version                    INTEGER NOT NULL CHECK(version >= 1)
);

CREATE TABLE IF NOT EXISTS workbench_stage_draft (
    definition_identifier        TEXT PRIMARY KEY,
    based_on_published_revision  INTEGER,
    draft_content_json           TEXT    NOT NULL,
    draft_hash                   TEXT    NOT NULL,
    saved_by_id                  TEXT    NOT NULL,
    saved_by_name                TEXT    NOT NULL,
    saved_at                     INTEGER NOT NULL,
    FOREIGN KEY(definition_identifier)
        REFERENCES workbench_stage_definition(definition_identifier) ON DELETE CASCADE,
    CHECK (length(draft_hash) = 64 AND draft_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench_stage_definition_revision (
    definition_identifier TEXT    NOT NULL,
    revision_number       INTEGER NOT NULL CHECK(revision_number >= 1),
    sequence_number       INTEGER NOT NULL CHECK(sequence_number >= 1),
    display_name          TEXT    NOT NULL,
    description           TEXT    NOT NULL,
    stage_rules           TEXT    NOT NULL,
    allowed_run_modes_json TEXT   NOT NULL,
    definition_hash       TEXT    NOT NULL,
    hash_schema           TEXT    NOT NULL DEFAULT 'workbench-stage-revision@1',
    execution_defaults_json TEXT,
    delivery_contract_json  TEXT,
    created_by_id         TEXT    NOT NULL,
    created_by_name       TEXT    NOT NULL,
    created_at            INTEGER NOT NULL,
    published_at          INTEGER NOT NULL,
    PRIMARY KEY(definition_identifier, revision_number),
    FOREIGN KEY(definition_identifier)
        REFERENCES workbench_stage_definition(definition_identifier) ON DELETE RESTRICT,
    CHECK (length(definition_hash) = 64
        AND definition_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench_stage_definition_command (
    definition_identifier TEXT    NOT NULL,
    revision_number       INTEGER NOT NULL,
    command_order         INTEGER NOT NULL CHECK(command_order >= 0),
    capability_identifier TEXT    NOT NULL,
    capability_version    TEXT    NOT NULL,
    capability_hash       TEXT    NOT NULL,
    PRIMARY KEY(definition_identifier, revision_number, command_order),
    UNIQUE(definition_identifier, revision_number, capability_identifier),
    FOREIGN KEY(definition_identifier, revision_number)
        REFERENCES workbench_stage_definition_revision(
            definition_identifier, revision_number) ON DELETE CASCADE,
    CHECK (length(capability_hash) = 64
        AND capability_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench_stage_definition_skill (
    definition_identifier TEXT    NOT NULL,
    revision_number       INTEGER NOT NULL,
    skill_order           INTEGER NOT NULL CHECK(skill_order >= 0),
    capability_identifier TEXT    NOT NULL,
    capability_version    TEXT    NOT NULL,
    capability_hash       TEXT    NOT NULL,
    required              INTEGER NOT NULL CHECK(required IN (0, 1)),
    PRIMARY KEY(definition_identifier, revision_number, skill_order),
    UNIQUE(definition_identifier, revision_number, capability_identifier),
    FOREIGN KEY(definition_identifier, revision_number)
        REFERENCES workbench_stage_definition_revision(
            definition_identifier, revision_number) ON DELETE CASCADE,
    CHECK (length(capability_hash) = 64
        AND capability_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench_stage_definition_mcp_server (
    definition_identifier TEXT    NOT NULL,
    revision_number       INTEGER NOT NULL,
    mcp_order             INTEGER NOT NULL CHECK(mcp_order >= 0),
    capability_identifier TEXT    NOT NULL,
    capability_version    TEXT    NOT NULL,
    capability_hash       TEXT    NOT NULL,
    required              INTEGER NOT NULL CHECK(required IN (0, 1)),
    maximum_access        TEXT    NOT NULL CHECK(maximum_access IN ('READ', 'WRITE')),
    transport             TEXT    NOT NULL CHECK(transport IN ('STDIO', 'STREAMABLE_HTTP')),
    PRIMARY KEY(definition_identifier, revision_number, mcp_order),
    UNIQUE(definition_identifier, revision_number, capability_identifier),
    FOREIGN KEY(definition_identifier, revision_number)
        REFERENCES workbench_stage_definition_revision(
            definition_identifier, revision_number) ON DELETE CASCADE,
    CHECK (length(capability_hash) = 64
        AND capability_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench (
    id                                TEXT    PRIMARY KEY,
    owner_id                          TEXT    NOT NULL,
    owner_name                        TEXT    NOT NULL,
    title                             TEXT    NOT NULL,
    original_goal                     TEXT    NOT NULL,
    agent_type                        TEXT    NOT NULL,
    environment                       TEXT,
    workspace_root                    TEXT    NOT NULL,
    primary_repository_key            TEXT    NOT NULL,
    repository_scope_hash             TEXT    NOT NULL,
    creation_snapshot_id              TEXT    NOT NULL,
    creation_snapshot_topology_hash   TEXT    NOT NULL,
    creation_snapshot_state_hash      TEXT    NOT NULL,
    creation_snapshot_repository_count INTEGER NOT NULL,
    active_write_run_id               TEXT,
    use_worktree                      INTEGER NOT NULL DEFAULT 0,
    worktree_path                     TEXT,
    worktree_branch                   TEXT,
    status                            TEXT    NOT NULL,
    created_at                        INTEGER NOT NULL,
    updated_at                        INTEGER NOT NULL,
    version                           INTEGER NOT NULL,
    FOREIGN KEY(creation_snapshot_id)
        REFERENCES workspace_snapshot(snapshot_id) ON DELETE RESTRICT,
    CHECK (use_worktree IN (0, 1)),
    CHECK (worktree_path IS NULL OR length(worktree_path) BETWEEN 1 AND 4096),
    CHECK (worktree_branch IS NULL OR length(worktree_branch) BETWEEN 1 AND 512),
    CHECK (use_worktree = 0 OR worktree_path IS NOT NULL),
    CHECK (length(id) BETWEEN 1 AND 128),
    CHECK (length(owner_id) BETWEEN 1 AND 128),
    CHECK (length(owner_name) BETWEEN 1 AND 256),
    CHECK (length(title) BETWEEN 1 AND 512),
    CHECK (length(original_goal) BETWEEN 1 AND 16000),
    CHECK (agent_type IN ('CODEX', 'CLAUDE', 'NATIVE')),
    CHECK (environment IS NULL OR length(environment) BETWEEN 1 AND 256),
    CHECK (length(workspace_root) BETWEEN 1 AND 4096),
    CHECK (length(primary_repository_key) BETWEEN 1 AND 512),
    CHECK (length(repository_scope_hash) = 64
        AND repository_scope_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(creation_snapshot_topology_hash) = 64
        AND creation_snapshot_topology_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(creation_snapshot_state_hash) = 64
        AND creation_snapshot_state_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (creation_snapshot_repository_count >= 1),
    CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    CHECK (updated_at >= created_at),
    CHECK (version >= 0)
);

CREATE TABLE IF NOT EXISTS workbench_repository_scope (
    workbench_id        TEXT    NOT NULL,
    repository_key     TEXT    NOT NULL,
    relative_path      TEXT    NOT NULL,
    repository_root    TEXT    NOT NULL,
    root_fingerprint   TEXT    NOT NULL,
    primary_repository INTEGER NOT NULL,
    PRIMARY KEY(workbench_id, repository_key),
    UNIQUE(workbench_id, repository_root),
    FOREIGN KEY(workbench_id) REFERENCES workbench(id) ON DELETE CASCADE,
    CHECK (length(repository_key) BETWEEN 1 AND 512),
    CHECK (relative_path = repository_key),
    CHECK (length(repository_root) BETWEEN 1 AND 4096),
    CHECK (length(root_fingerprint) = 64
        AND root_fingerprint NOT GLOB '*[^0-9a-f]*'),
    CHECK (primary_repository IN (0, 1))
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_workbench_scope_one_primary
    ON workbench_repository_scope(workbench_id) WHERE primary_repository = 1;

-- Workbench Stage Instance。Stage Snapshot 创建后不可变，不回查当前 Stage Catalog。
CREATE TABLE IF NOT EXISTS workbench_stage (
    workbench_id                TEXT    NOT NULL,
    stage_instance_identifier   TEXT    NOT NULL,
    definition_identifier       TEXT    NOT NULL,
    definition_revision         INTEGER NOT NULL,
    definition_hash             TEXT    NOT NULL,
    sequence_number             INTEGER NOT NULL,
    stage_snapshot_json         TEXT    NOT NULL,
    stage_snapshot_hash         TEXT    NOT NULL,
    status                      TEXT    NOT NULL,
    conversation_generation     INTEGER NOT NULL,
    active_run_id               TEXT,
    active_run_mode             TEXT,
    active_run_prepared_at      INTEGER,
    last_activity_at            INTEGER,
    completed_at                INTEGER,
    PRIMARY KEY(workbench_id, stage_instance_identifier),
    UNIQUE(workbench_id, definition_identifier),
    UNIQUE(workbench_id, sequence_number),
    FOREIGN KEY(workbench_id) REFERENCES workbench(id) ON DELETE CASCADE,
    CHECK (length(stage_instance_identifier) BETWEEN 1 AND 128),
    CHECK (length(definition_identifier) BETWEEN 1 AND 128),
    CHECK (definition_revision >= 1),
    CHECK (sequence_number >= 1),
    CHECK (length(definition_hash) = 64
        AND definition_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(stage_snapshot_json) >= 2),
    CHECK (length(stage_snapshot_hash) = 64
        AND stage_snapshot_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (status IN ('NOT_STARTED', 'IN_PROGRESS', 'HUMAN_COMPLETED')),
    CHECK (conversation_generation >= 0),
    CHECK (active_run_mode IS NULL
        OR active_run_mode IN ('DISCUSS_READ_ONLY', 'MODIFY_WORKSPACE')),
    CHECK ((active_run_id IS NULL AND active_run_mode IS NULL
            AND active_run_prepared_at IS NULL)
        OR (active_run_id IS NOT NULL AND active_run_mode IS NOT NULL
            AND active_run_prepared_at IS NOT NULL)),
    CHECK (status = 'HUMAN_COMPLETED' OR completed_at IS NULL),
    CHECK (status <> 'HUMAN_COMPLETED' OR completed_at IS NOT NULL)
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_workbench_stage_one_modify_run
    ON workbench_stage(workbench_id) WHERE active_run_mode = 'MODIFY_WORKSPACE';

CREATE TABLE IF NOT EXISTS workbench_stage_conversation (
    workbench_id                TEXT    NOT NULL,
    stage_instance_identifier   TEXT    NOT NULL,
    generation                  INTEGER NOT NULL,
    session_id                  TEXT    NOT NULL,
    created_by_id               TEXT    NOT NULL,
    created_by_name             TEXT    NOT NULL,
    created_at                  INTEGER NOT NULL,
    retired_at                  INTEGER,
    PRIMARY KEY(workbench_id, stage_instance_identifier, generation),
    UNIQUE(session_id),
    FOREIGN KEY(workbench_id, stage_instance_identifier)
        REFERENCES workbench_stage(
            workbench_id, stage_instance_identifier) ON DELETE CASCADE,
    CHECK (generation >= 0),
    CHECK (length(session_id) BETWEEN 1 AND 128),
    CHECK (length(created_by_id) BETWEEN 1 AND 128),
    CHECK (length(created_by_name) BETWEEN 1 AND 256),
    CHECK (retired_at IS NULL OR retired_at >= created_at)
);

CREATE UNIQUE INDEX IF NOT EXISTS
    idx_workbench_stage_conversation_exact_binding
    ON workbench_stage_conversation(
        workbench_id, stage_instance_identifier, generation, session_id);

-- Stage Run 只引用冻结 Stage Snapshot 和精确 Stage Instance。
CREATE TABLE IF NOT EXISTS workbench_stage_run_snapshot (
    run_id                           TEXT    PRIMARY KEY,
    workbench_id                     TEXT    NOT NULL,
    stage_instance_identifier        TEXT    NOT NULL,
    stage_definition_identifier      TEXT    NOT NULL,
    stage_definition_revision        INTEGER NOT NULL,
    stage_snapshot_hash              TEXT    NOT NULL,
    submission_idempotency_key       TEXT    NOT NULL,
    submission_request_hash          TEXT    NOT NULL,
    run_mode                         TEXT    NOT NULL,
    repository_scope_hash            TEXT    NOT NULL,
    workspace_snapshot_id            TEXT    NOT NULL,
    workspace_snapshot_topology_hash TEXT    NOT NULL,
    workspace_snapshot_state_hash    TEXT    NOT NULL,
    workspace_snapshot_repository_count INTEGER NOT NULL,
    capability_bindings_json         TEXT    NOT NULL,
    capability_snapshot_hash         TEXT    NOT NULL,
    command_binding_json             TEXT,
    command_binding_hash             TEXT,
    context_version                  INTEGER NOT NULL,
    context_hash                     TEXT    NOT NULL,
    context_documents_json           TEXT    NOT NULL,
    prompt_parts_json                TEXT    NOT NULL,
    prompt_hash                      TEXT    NOT NULL,
    attachments_json                 TEXT    NOT NULL DEFAULT '[]',
    runtime_enforcement_json         TEXT    NOT NULL,
    created_at                       INTEGER NOT NULL,
    FOREIGN KEY(workbench_id) REFERENCES workbench(id) ON DELETE RESTRICT,
    FOREIGN KEY(workbench_id, stage_instance_identifier)
        REFERENCES workbench_stage(workbench_id, stage_instance_identifier)
        ON DELETE RESTRICT,
    FOREIGN KEY(workspace_snapshot_id)
        REFERENCES workspace_snapshot(snapshot_id) ON DELETE RESTRICT,
    UNIQUE(workbench_id, stage_instance_identifier,
        submission_idempotency_key),
    CHECK (length(stage_instance_identifier) BETWEEN 1 AND 128),
    CHECK (stage_definition_revision >= 1),
    CHECK (length(stage_snapshot_hash) = 64
        AND stage_snapshot_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(submission_idempotency_key) BETWEEN 1 AND 128),
    CHECK (length(submission_request_hash) = 64
        AND submission_request_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (run_mode IN ('DISCUSS_READ_ONLY', 'MODIFY_WORKSPACE')),
    CHECK (length(repository_scope_hash) = 64
        AND repository_scope_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(workspace_snapshot_topology_hash) = 64
        AND workspace_snapshot_topology_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(workspace_snapshot_state_hash) = 64
        AND workspace_snapshot_state_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (workspace_snapshot_repository_count >= 1),
    CHECK (length(capability_snapshot_hash) = 64
        AND capability_snapshot_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK ((command_binding_json IS NULL AND command_binding_hash IS NULL)
        OR (command_binding_json IS NOT NULL
            AND length(command_binding_hash) = 64
            AND command_binding_hash NOT GLOB '*[^0-9a-f]*')),
    CHECK (context_version >= 0),
    CHECK (length(context_hash) = 64
        AND context_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(prompt_hash) = 64
        AND prompt_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE UNIQUE INDEX IF NOT EXISTS
    idx_workbench_stage_run_snapshot_prompt_binding
    ON workbench_stage_run_snapshot(run_id, prompt_hash, created_at);

CREATE INDEX IF NOT EXISTS idx_workbench_stage_run_snapshot_workbench
    ON workbench_stage_run_snapshot(workbench_id, created_at DESC);

-- Stage Runtime 的私有 Prompt；公开 API 只暴露 Snapshot Hash。
CREATE TABLE IF NOT EXISTS workbench_stage_run_prompt_payload (
    run_id            TEXT    PRIMARY KEY,
    final_prompt      TEXT    NOT NULL,
    prompt_hash       TEXT    NOT NULL,
    history_delivery  TEXT    NOT NULL,
    created_at        INTEGER NOT NULL,
    FOREIGN KEY(run_id, prompt_hash, created_at)
        REFERENCES workbench_stage_run_snapshot(run_id, prompt_hash, created_at)
        ON DELETE RESTRICT,
    CHECK (length(trim(final_prompt)) >= 1),
    CHECK (length(prompt_hash) = 64
        AND prompt_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (history_delivery IN ('PROMPT_PREFIX', 'PROVIDER_RESUME', 'TYPED'))
);

CREATE INDEX IF NOT EXISTS idx_workbench_owner_updated
    ON workbench(owner_id, updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_workbench_status_updated
    ON workbench(status, updated_at DESC);

-- Admin 对异常 Workbench Run 的停止/对账动作只追加审计，不借用 Owner 身份。
CREATE TABLE IF NOT EXISTS workbench_admin_audit (
    audit_id            INTEGER PRIMARY KEY AUTOINCREMENT,
    workbench_id        TEXT    NOT NULL,
    run_id              TEXT    NOT NULL,
    action              TEXT    NOT NULL,
    outcome             TEXT    NOT NULL,
    administrator_id    TEXT    NOT NULL,
    administrator_name  TEXT    NOT NULL,
    occurred_at          INTEGER NOT NULL,
    FOREIGN KEY(workbench_id) REFERENCES workbench(id) ON DELETE RESTRICT,
    CHECK (length(run_id) BETWEEN 1 AND 128),
    CHECK (action IN ('STOP', 'RECONCILE')),
    CHECK (length(outcome) BETWEEN 1 AND 64
        AND outcome GLOB '[A-Z]*' AND outcome NOT GLOB '*[^A-Z0-9_]*'),
    CHECK (length(administrator_id) BETWEEN 1 AND 128),
    CHECK (length(administrator_name) BETWEEN 1 AND 256),
    CHECK (occurred_at >= 0)
);

CREATE INDEX IF NOT EXISTS idx_workbench_admin_audit_workbench
    ON workbench_admin_audit(workbench_id, occurred_at DESC, audit_id DESC);

-- Stage 上传附件只保存逻辑身份和不可逆摘要；storage_key 是服务端不透明键。
CREATE TABLE IF NOT EXISTS workbench_stage_uploaded_attachment (
    attachment_id              TEXT    PRIMARY KEY,
    owner_id                   TEXT    NOT NULL,
    owner_name                 TEXT    NOT NULL,
    workbench_id               TEXT    NOT NULL,
    stage_instance_identifier  TEXT    NOT NULL,
    conversation_id            TEXT    NOT NULL,
    conversation_generation    INTEGER NOT NULL,
    display_name               TEXT    NOT NULL,
    media_type                 TEXT    NOT NULL,
    size_bytes                 INTEGER NOT NULL,
    sha256                     TEXT    NOT NULL,
    storage_key                TEXT    NOT NULL UNIQUE,
    status                     TEXT    NOT NULL,
    bound_run_id               TEXT,
    created_at                 INTEGER NOT NULL,
    expires_at                 INTEGER NOT NULL,
    updated_at                 INTEGER NOT NULL,
    version                    INTEGER NOT NULL,
    FOREIGN KEY(
        workbench_id, stage_instance_identifier,
        conversation_generation, conversation_id)
        REFERENCES workbench_stage_conversation(
            workbench_id, stage_instance_identifier,
            generation, session_id) ON DELETE RESTRICT,
    CHECK (length(attachment_id) BETWEEN 1 AND 128),
    CHECK (length(owner_id) BETWEEN 1 AND 128),
    CHECK (length(owner_name) BETWEEN 1 AND 256),
    CHECK (length(stage_instance_identifier) BETWEEN 1 AND 128),
    CHECK (length(conversation_id) BETWEEN 1 AND 128),
    CHECK (conversation_generation >= 0),
    CHECK (length(display_name) BETWEEN 1 AND 255),
    CHECK (instr(display_name, '/') = 0
        AND instr(display_name, char(92)) = 0),
    CHECK (length(media_type) BETWEEN 1 AND 160),
    CHECK (size_bytes BETWEEN 1 AND 2147483647),
    CHECK (length(sha256) = 64
        AND sha256 NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(storage_key) = 64
        AND storage_key NOT GLOB '*[^0-9a-f]*'),
    CHECK (status IN ('AVAILABLE', 'BOUND', 'RELEASE_PENDING')),
    CHECK ((status = 'AVAILABLE' AND bound_run_id IS NULL)
        OR (status = 'BOUND' AND bound_run_id IS NOT NULL)
        OR status = 'RELEASE_PENDING'),
    CHECK (expires_at >= created_at),
    CHECK (updated_at >= created_at),
    CHECK (version >= 0)
);

CREATE INDEX IF NOT EXISTS idx_workbench_stage_uploaded_attachment_quota
    ON workbench_stage_uploaded_attachment(
        owner_id, workbench_id, stage_instance_identifier,
        conversation_id, conversation_generation, status, expires_at);

CREATE INDEX IF NOT EXISTS idx_workbench_stage_uploaded_attachment_cleanup
    ON workbench_stage_uploaded_attachment(
        status, expires_at, attachment_id);

CREATE TABLE IF NOT EXISTS workbench_creation_request (
    owner_id        TEXT    NOT NULL,
    owner_name      TEXT    NOT NULL,
    idempotency_key TEXT    NOT NULL,
    request_hash    TEXT    NOT NULL,
    workbench_id    TEXT    NOT NULL,
    created_at      INTEGER NOT NULL,
    PRIMARY KEY(owner_id, idempotency_key),
    UNIQUE(workbench_id),
    FOREIGN KEY(workbench_id) REFERENCES workbench(id) ON DELETE RESTRICT,
    CHECK (length(owner_id) BETWEEN 1 AND 128),
    CHECK (length(owner_name) BETWEEN 1 AND 256),
    CHECK (length(idempotency_key) BETWEEN 1 AND 128),
    CHECK (length(request_hash) = 64
        AND request_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench_stage_conversation_restart_receipt (
    owner_id                   TEXT    NOT NULL,
    owner_name                 TEXT    NOT NULL,
    idempotency_key            TEXT    NOT NULL,
    workbench_id               TEXT    NOT NULL,
    stage_instance_identifier  TEXT    NOT NULL,
    previous_session_id        TEXT    NOT NULL,
    session_id                 TEXT    NOT NULL,
    conversation_generation    INTEGER NOT NULL,
    workbench_version          INTEGER NOT NULL,
    created_at                 INTEGER NOT NULL,
    PRIMARY KEY(owner_id, idempotency_key),
    UNIQUE(session_id),
    FOREIGN KEY(workbench_id, stage_instance_identifier)
        REFERENCES workbench_stage(
            workbench_id, stage_instance_identifier) ON DELETE RESTRICT,
    FOREIGN KEY(previous_session_id)
        REFERENCES chat_session(id) ON DELETE RESTRICT,
    FOREIGN KEY(session_id)
        REFERENCES chat_session(id) ON DELETE RESTRICT,
    CHECK (length(owner_id) BETWEEN 1 AND 128),
    CHECK (length(owner_name) BETWEEN 1 AND 256),
    CHECK (length(idempotency_key) BETWEEN 1 AND 128),
    CHECK (length(stage_instance_identifier) BETWEEN 1 AND 128),
    CHECK (length(previous_session_id) BETWEEN 1 AND 128),
    CHECK (length(session_id) BETWEEN 1 AND 128),
    CHECK (previous_session_id <> session_id),
    CHECK (conversation_generation >= 1),
    CHECK (workbench_version >= 0)
);

CREATE INDEX IF NOT EXISTS idx_workbench_stage_conversation_restart_created
    ON workbench_stage_conversation_restart_receipt(
        workbench_id, stage_instance_identifier, created_at DESC);

-- ============ Workbench 托管交付与交接（M1） ============

CREATE TABLE IF NOT EXISTS workbench_context (
    workbench_id TEXT    NOT NULL PRIMARY KEY,
    version      INTEGER NOT NULL,
    FOREIGN KEY (workbench_id) REFERENCES workbench(id) ON DELETE RESTRICT,
    CHECK (version >= 0)
);

CREATE TABLE IF NOT EXISTS workbench_context_candidate (
    candidate_id                   TEXT    NOT NULL PRIMARY KEY,
    workbench_id                   TEXT    NOT NULL,
    artifact_id                    TEXT    NOT NULL,
    source_kind                    TEXT    NOT NULL,
    source_stage_instance_identifier TEXT NOT NULL,
    source_run_id                  TEXT    NOT NULL,
    contract_id                    TEXT    NOT NULL,
    title                          TEXT    NOT NULL,
    summary                        TEXT,
    canonical_json                 TEXT    NOT NULL,
    markdown_projection            TEXT    NOT NULL,
    markdown_template_version      TEXT    NOT NULL,
    content_hash                   TEXT    NOT NULL,
    status                         TEXT    NOT NULL,
    version                        INTEGER NOT NULL,
    created_at                     INTEGER NOT NULL,
    FOREIGN KEY (workbench_id) REFERENCES workbench(id) ON DELETE RESTRICT,
    FOREIGN KEY (source_run_id) REFERENCES chat_run(id) ON DELETE RESTRICT,
    UNIQUE (source_run_id, contract_id, content_hash),
    CHECK (source_kind = 'MANAGED_ARTIFACT'),
    CHECK (status IN ('DRAFT', 'PUBLISHED', 'REJECTED')),
    CHECK (version >= 0),
    CHECK (length(candidate_id) BETWEEN 1 AND 128),
    CHECK (length(artifact_id) BETWEEN 1 AND 128),
    CHECK (length(contract_id) BETWEEN 1 AND 64),
    CHECK (length(content_hash) = 64
        AND content_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(canonical_json) BETWEEN 1 AND 65536),
    CHECK (length(markdown_projection) BETWEEN 1 AND 65536)
);

CREATE INDEX IF NOT EXISTS idx_workbench_context_candidate_stage
    ON workbench_context_candidate(
        workbench_id, source_stage_instance_identifier, created_at DESC);

CREATE TABLE IF NOT EXISTS workbench_context_revision (
    workbench_id              TEXT    NOT NULL,
    artifact_id               TEXT    NOT NULL,
    revision                  INTEGER NOT NULL,
    source_kind               TEXT    NOT NULL,
    candidate_id              TEXT    NOT NULL,
    contract_id               TEXT    NOT NULL,
    title                     TEXT    NOT NULL,
    summary                   TEXT,
    canonical_json            TEXT    NOT NULL,
    markdown_projection       TEXT    NOT NULL,
    markdown_template_version TEXT    NOT NULL,
    content_hash              TEXT    NOT NULL,
    confirmed_by_owner_id     TEXT    NOT NULL,
    confirmed_by_owner_name   TEXT    NOT NULL,
    confirmed_at              INTEGER NOT NULL,
    PRIMARY KEY (workbench_id, artifact_id, revision),
    FOREIGN KEY (workbench_id) REFERENCES workbench(id) ON DELETE RESTRICT,
    FOREIGN KEY (candidate_id) REFERENCES workbench_context_candidate(candidate_id)
        ON DELETE RESTRICT,
    UNIQUE (candidate_id),
    CHECK (source_kind = 'MANAGED_ARTIFACT'),
    CHECK (revision >= 1),
    CHECK (length(artifact_id) BETWEEN 1 AND 128),
    CHECK (length(content_hash) = 64
        AND content_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(canonical_json) BETWEEN 1 AND 65536)
);

CREATE TABLE IF NOT EXISTS workbench_stage_handoff (
    handoff_id                       TEXT    NOT NULL PRIMARY KEY,
    workbench_id                     TEXT    NOT NULL,
    artifact_id                      TEXT    NOT NULL,
    artifact_revision                INTEGER NOT NULL,
    content_hash                     TEXT    NOT NULL,
    target_stage_instance_identifier TEXT    NOT NULL,
    target_conversation_generation   INTEGER NOT NULL,
    request_fingerprint              TEXT    NOT NULL,
    idempotency_key                  TEXT    NOT NULL,
    target_run_id                    TEXT    NOT NULL,
    confirmed_by_owner_id            TEXT    NOT NULL,
    confirmed_by_owner_name          TEXT    NOT NULL,
    submitted_at                     INTEGER NOT NULL,
    status                           TEXT    NOT NULL,
    failure_code                     TEXT,
    version                          INTEGER NOT NULL,
    FOREIGN KEY (workbench_id) REFERENCES workbench(id) ON DELETE RESTRICT,
    FOREIGN KEY (workbench_id, artifact_id, artifact_revision)
        REFERENCES workbench_context_revision(
            workbench_id, artifact_id, revision) ON DELETE RESTRICT,
    FOREIGN KEY (target_run_id) REFERENCES chat_run(id) ON DELETE RESTRICT,
    UNIQUE (workbench_id, idempotency_key),
    UNIQUE (target_run_id),
    UNIQUE (workbench_id, target_stage_instance_identifier,
            target_conversation_generation),
    CHECK (status IN (
        'SUBMITTED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'INTERRUPTED')),
    CHECK (artifact_revision >= 1),
    CHECK (target_conversation_generation >= 1),
    CHECK (version >= 0),
    CHECK (length(content_hash) = 64
        AND content_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(request_fingerprint) = 64
        AND request_fingerprint NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench_stage_run_input (
    run_id                           TEXT    NOT NULL PRIMARY KEY,
    workbench_id                     TEXT    NOT NULL,
    artifact_id                      TEXT    NOT NULL,
    revision                         INTEGER NOT NULL,
    source_kind                      TEXT    NOT NULL,
    content_hash                     TEXT    NOT NULL,
    binding_hash                     TEXT    NOT NULL,
    target_stage_instance_identifier TEXT    NOT NULL,
    target_conversation_generation   INTEGER NOT NULL,
    handoff_id                       TEXT,
    FOREIGN KEY (run_id) REFERENCES chat_run(id) ON DELETE RESTRICT,
    FOREIGN KEY (workbench_id) REFERENCES workbench(id) ON DELETE RESTRICT,
    FOREIGN KEY (workbench_id, artifact_id, revision)
        REFERENCES workbench_context_revision(
            workbench_id, artifact_id, revision) ON DELETE RESTRICT,
    FOREIGN KEY (handoff_id) REFERENCES workbench_stage_handoff(handoff_id)
        ON DELETE RESTRICT,
    CHECK (source_kind = 'MANAGED_ARTIFACT'),
    CHECK (revision >= 1),
    CHECK (target_conversation_generation >= 1),
    CHECK (length(content_hash) = 64
        AND content_hash NOT GLOB '*[^0-9a-f]*'),
    CHECK (length(binding_hash) = 64
        AND binding_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE INDEX IF NOT EXISTS idx_workbench_stage_run_input_generation
    ON workbench_stage_run_input(
        workbench_id, target_stage_instance_identifier,
        target_conversation_generation);

CREATE TABLE IF NOT EXISTS workbench_delivery_collection (
    run_id         TEXT    NOT NULL PRIMARY KEY,
    contract_id    TEXT,
    status         TEXT    NOT NULL,
    candidate_id   TEXT,
    error_code     TEXT,
    attempt_count  INTEGER NOT NULL,
    next_retry_at  INTEGER,
    updated_at     INTEGER NOT NULL,
    FOREIGN KEY (run_id) REFERENCES chat_run(id) ON DELETE RESTRICT,
    FOREIGN KEY (candidate_id) REFERENCES workbench_context_candidate(candidate_id)
        ON DELETE RESTRICT,
    CHECK (status IN ('DONE', 'INVALID', 'RETRY_PENDING')),
    CHECK (attempt_count >= 0)
);

CREATE INDEX IF NOT EXISTS idx_workbench_delivery_collection_retry
    ON workbench_delivery_collection(status, next_retry_at, run_id);

CREATE TABLE IF NOT EXISTS workbench_delivery_revision_receipt (
    workbench_id         TEXT    NOT NULL,
    idempotency_key      TEXT    NOT NULL,
    source_candidate_id  TEXT    NOT NULL,
    request_fingerprint  TEXT    NOT NULL,
    new_candidate_id     TEXT    NOT NULL,
    created_at           INTEGER NOT NULL,
    PRIMARY KEY (workbench_id, idempotency_key),
    FOREIGN KEY (workbench_id) REFERENCES workbench(id) ON DELETE RESTRICT,
    FOREIGN KEY (source_candidate_id)
        REFERENCES workbench_context_candidate(candidate_id) ON DELETE RESTRICT,
    FOREIGN KEY (new_candidate_id)
        REFERENCES workbench_context_candidate(candidate_id) ON DELETE RESTRICT,
    CHECK (length(idempotency_key) BETWEEN 1 AND 128),
    CHECK (length(request_fingerprint) = 64
        AND request_fingerprint NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS workbench_delivery_collection_cursor (
    cursor_name         TEXT    NOT NULL PRIMARY KEY,
    last_finished_at    INTEGER NOT NULL,
    last_run_id         TEXT    NOT NULL,
    updated_at          INTEGER NOT NULL,
    CHECK (length(cursor_name) BETWEEN 1 AND 64),
    CHECK (last_finished_at >= 0),
    CHECK (length(last_run_id) BETWEEN 0 AND 128)
);

-- ============ 统一 Chat/Workbench：模式（ChatMode）与交接（HandoffDocument） ============

-- chat_session 模式绑定与切换血缘（DDL 追加列见 SqliteInitializer；新列全部可空，NULL = 原纯 Chat 行为）
-- mode_id / mode_snapshot / switched_from_session_id / handoff_document_id

CREATE TABLE IF NOT EXISTS chat_mode (
    id                 TEXT PRIMARY KEY,
    user_id            TEXT    NOT NULL,
    identifier         TEXT    NOT NULL,
    display_name       TEXT    NOT NULL,
    description        TEXT,
    default_prompt     TEXT,
    permission_mode    TEXT,
    model              TEXT,
    effort             TEXT,
    source_revision_id INTEGER,
    created_at         TEXT    NOT NULL,
    updated_at         TEXT    NOT NULL,
    version            INTEGER NOT NULL DEFAULT 0,
    UNIQUE (user_id, identifier),
    CHECK (length(user_id) BETWEEN 1 AND 128),
    CHECK (length(identifier) BETWEEN 1 AND 128),
    CHECK (length(display_name) BETWEEN 1 AND 128),
    CHECK (permission_mode IS NULL OR permission_mode IN (
        'acceptEdits', 'auto', 'bypassPermissions', 'manual', 'dontAsk', 'plan')),
    CHECK (effort IS NULL OR effort IN ('low', 'medium', 'high')),
    CHECK (version >= 0)
);

CREATE INDEX IF NOT EXISTS idx_chat_mode_user ON chat_mode(user_id);

CREATE TABLE IF NOT EXISTS chat_mode_command (
    id                   INTEGER PRIMARY KEY AUTOINCREMENT,
    mode_id              TEXT    NOT NULL,
    capability_identifier TEXT   NOT NULL,
    capability_version   TEXT    NOT NULL,
    capability_hash      TEXT    NOT NULL,
    sort_order           INTEGER NOT NULL DEFAULT 0,
    FOREIGN KEY (mode_id) REFERENCES chat_mode(id) ON DELETE CASCADE,
    UNIQUE (mode_id, capability_identifier),
    CHECK (length(capability_identifier) BETWEEN 1 AND 128),
    CHECK (length(capability_version) BETWEEN 1 AND 80),
    CHECK (length(capability_hash) = 64 AND capability_hash GLOB '*[^0-9a-f]*' = 0),
    CHECK (sort_order >= 0)
);

CREATE TABLE IF NOT EXISTS chat_mode_skill (
    id                   INTEGER PRIMARY KEY AUTOINCREMENT,
    mode_id              TEXT    NOT NULL,
    capability_identifier TEXT   NOT NULL,
    capability_version   TEXT    NOT NULL,
    capability_hash      TEXT    NOT NULL,
    sort_order           INTEGER NOT NULL DEFAULT 0,
    FOREIGN KEY (mode_id) REFERENCES chat_mode(id) ON DELETE CASCADE,
    UNIQUE (mode_id, capability_identifier),
    CHECK (length(capability_identifier) BETWEEN 1 AND 128),
    CHECK (length(capability_version) BETWEEN 1 AND 80),
    CHECK (length(capability_hash) = 64 AND capability_hash GLOB '*[^0-9a-f]*' = 0),
    CHECK (sort_order >= 0)
);

CREATE TABLE IF NOT EXISTS chat_mode_mcp_server (
    id                   INTEGER PRIMARY KEY AUTOINCREMENT,
    mode_id              TEXT    NOT NULL,
    capability_identifier TEXT   NOT NULL,
    capability_version   TEXT    NOT NULL,
    capability_hash      TEXT    NOT NULL,
    maximum_access       TEXT    NOT NULL CHECK (maximum_access IN ('READ', 'WRITE')),
    transport            TEXT    NOT NULL CHECK (transport IN ('STDIO', 'STREAMABLE_HTTP')),
    sort_order           INTEGER NOT NULL DEFAULT 0,
    FOREIGN KEY (mode_id) REFERENCES chat_mode(id) ON DELETE CASCADE,
    UNIQUE (mode_id, capability_identifier),
    CHECK (length(capability_identifier) BETWEEN 1 AND 128),
    CHECK (length(capability_version) BETWEEN 1 AND 80),
    CHECK (length(capability_hash) = 64 AND capability_hash GLOB '*[^0-9a-f]*' = 0),
    CHECK (sort_order >= 0)
);

-- 模式切换交接记录：不可变、无状态机；(from_session_id, idempotency_key) 唯一兜底重复提交。
-- to_session_id 不设外键：新会话与交接在同一事务内先插会话再插交接，避免环状 FK 依赖。
CREATE TABLE IF NOT EXISTS handoff_document (
    id               TEXT PRIMARY KEY,
    from_session_id  TEXT    NOT NULL,
    to_session_id    TEXT    NOT NULL,
    from_mode_id     TEXT,
    to_mode_id       TEXT,
    file_path        TEXT    NOT NULL,
    idempotency_key  TEXT    NOT NULL,
    created_at       TEXT    NOT NULL,
    FOREIGN KEY (from_session_id) REFERENCES chat_session(id) ON DELETE CASCADE,
    UNIQUE (from_session_id, idempotency_key),
    CHECK (length(from_session_id) BETWEEN 1 AND 128),
    CHECK (length(to_session_id) BETWEEN 1 AND 128),
    CHECK (length(file_path) BETWEEN 1 AND 1024),
    CHECK (length(idempotency_key) BETWEEN 1 AND 128),
    CHECK (from_session_id <> to_session_id)
);

CREATE INDEX IF NOT EXISTS idx_handoff_document_to_session
    ON handoff_document(to_session_id);
