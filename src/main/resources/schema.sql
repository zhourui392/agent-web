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
    CHECK (provider IN ('CODEX', 'ANTIGRAVITY', 'NATIVE')),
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
    agent_type      TEXT    NOT NULL DEFAULT 'CODEX',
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

-- 聊天模式使用的能力来源与版本。表名沿用既有 SQLite 布局。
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

-- chat_session 模式绑定与切换血缘（DDL 追加列见 SqliteInitializer；新列全部可空，NULL = 原纯 Chat 行为）
-- mode_id / mode_snapshot / switched_from_session_id / handoff_document_id

CREATE TABLE IF NOT EXISTS chat_mode (
    id                 TEXT PRIMARY KEY,
    user_id            TEXT    NOT NULL,
    identifier         TEXT    NOT NULL,
    display_name       TEXT    NOT NULL,
    description        TEXT,
    default_prompt     TEXT,
    model              TEXT,
    effort             TEXT,
    source_revision_id INTEGER,
    -- 主 Agent 编排策略 JSON，NULL 表示关闭编排
    orchestration_policy_json TEXT,
    created_at         TEXT    NOT NULL,
    updated_at         TEXT    NOT NULL,
    version            INTEGER NOT NULL DEFAULT 0,
    UNIQUE (user_id, identifier),
    CHECK (length(user_id) BETWEEN 1 AND 128),
    CHECK (length(identifier) BETWEEN 1 AND 128),
    CHECK (length(display_name) BETWEEN 1 AND 128),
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

-- 管理员定义的可复用子 agent。运行配置冻结在 revision，草稿不参与执行。
CREATE TABLE IF NOT EXISTS sub_agent_definition (
    id                  TEXT PRIMARY KEY,
    mention_name        TEXT NOT NULL UNIQUE,
    display_name        TEXT NOT NULL,
    description         TEXT NOT NULL DEFAULT '',
    enabled             INTEGER NOT NULL DEFAULT 0 CHECK (enabled IN (0, 1)),
    draft_json          TEXT NOT NULL,
    published_revision  INTEGER CHECK (published_revision IS NULL OR published_revision > 0),
    version             INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at          INTEGER NOT NULL,
    updated_at          INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS sub_agent_revision (
    agent_id            TEXT NOT NULL,
    revision            INTEGER NOT NULL CHECK (revision > 0),
    config_json         TEXT NOT NULL,
    config_hash         TEXT NOT NULL,
    schema_version      TEXT NOT NULL,
    published_by        TEXT NOT NULL,
    published_at        INTEGER NOT NULL,
    PRIMARY KEY (agent_id, revision),
    FOREIGN KEY (agent_id) REFERENCES sub_agent_definition(id) ON DELETE CASCADE,
    CHECK (length(config_hash) = 64 AND config_hash NOT GLOB '*[^0-9a-f]*')
);

CREATE TABLE IF NOT EXISTS sub_agent_grant (
    agent_id            TEXT NOT NULL,
    user_id             TEXT NOT NULL,
    granted_by          TEXT NOT NULL,
    granted_at          INTEGER NOT NULL,
    PRIMARY KEY (agent_id, user_id),
    FOREIGN KEY (agent_id) REFERENCES sub_agent_definition(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_sub_agent_grant_user
    ON sub_agent_grant(user_id, agent_id);

-- 一项父 ChatRun 可拥有多个独立子 agent 调用。
CREATE TABLE IF NOT EXISTS sub_agent_invocation_batch (
    run_id              TEXT PRIMARY KEY,
    request_hash        TEXT NOT NULL,
    context_json        TEXT NOT NULL,
    outcome             TEXT,
    version             INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at          INTEGER NOT NULL,
    finished_at         INTEGER,
    FOREIGN KEY (run_id) REFERENCES chat_run(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS sub_agent_invocation (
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
);

CREATE INDEX IF NOT EXISTS idx_sub_agent_invocation_run
    ON sub_agent_invocation(run_id, ordinal);

-- 主 Agent 动态角色委派表（兼容 LEGACY_MCP 与 STATE_MACHINE 两种驱动模式）
CREATE TABLE IF NOT EXISTS agent_delegation (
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
        'SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED'
    )),
    snapshot_json         TEXT    NOT NULL,
    runtime_handle_json   TEXT,
    resume_id             TEXT,
    output_text           TEXT    NOT NULL DEFAULT '',
    worktree_json         TEXT,
    integration_status    TEXT    NOT NULL DEFAULT 'NONE' CHECK (integration_status IN (
        'NONE', 'UNMERGED', 'INTEGRATED', 'CONFLICT', 'DISCARDED'
    )),
    cleanup_status        TEXT    NOT NULL DEFAULT 'NONE' CHECK (cleanup_status IN (
        'NONE', 'ACTIVE', 'CLEANED', 'CLEANUP_FAILED'
    )),
    failure_code          TEXT,
    public_error          TEXT,
    version               INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at            INTEGER NOT NULL,
    started_at            INTEGER,
    finished_at           INTEGER,
    CHECK (parent_run_id IS NOT NULL OR plan_id IS NOT NULL),
    FOREIGN KEY (parent_run_id) REFERENCES chat_run(id) ON DELETE CASCADE,
    FOREIGN KEY (plan_id) REFERENCES agent_orchestration_plan(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_agent_delegation_parent_status
    ON agent_delegation(parent_run_id, status);
CREATE INDEX IF NOT EXISTS idx_agent_delegation_created
    ON agent_delegation(created_at DESC);

-- 委派代码合入审计表
CREATE TABLE IF NOT EXISTS agent_delegation_merge_log (
    id                  TEXT PRIMARY KEY,
    delegation_id       TEXT NOT NULL,
    repo_rel_path       TEXT NOT NULL,
    strategy            TEXT NOT NULL CHECK (strategy IN ('MERGE_NO_FF', 'SQUASH_COMMIT')),
    before_commit       TEXT NOT NULL,
    after_commit        TEXT,
    outcome             TEXT NOT NULL CHECK (outcome IN ('INTEGRATED', 'CONFLICT', 'REJECTED', 'FAILED')),
    conflict_files_json TEXT,
    created_at          INTEGER NOT NULL,
    FOREIGN KEY (delegation_id) REFERENCES agent_delegation(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_delegation_merge_log_del
    ON agent_delegation_merge_log(delegation_id, created_at);

-- 编排计划主表（独立主键 id，兼容 LEGACY_MCP 与 STATE_MACHINE）
CREATE TABLE IF NOT EXISTS agent_orchestration_plan (
    id                     TEXT    PRIMARY KEY,
    parent_run_id          TEXT,
    owner_user_id          TEXT    NOT NULL,
    title                  TEXT    NOT NULL DEFAULT '',
    requirement_text       TEXT    NOT NULL DEFAULT '',
    workspace_root         TEXT,
    target_services_json   TEXT    NOT NULL DEFAULT '[]',
    execution_engine       TEXT    NOT NULL DEFAULT 'LEGACY_MCP' CHECK (execution_engine IN ('STATE_MACHINE', 'LEGACY_MCP')),
    workflow_state         TEXT,
    hitl_policy            TEXT    NOT NULL DEFAULT 'TIERED' CHECK (hitl_policy IN ('TIERED', 'AUTO', 'CONSERVATIVE')),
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
    approval_mode          TEXT    NOT NULL CHECK (approval_mode IN ('AUTO_EXECUTE', 'CONFIRM_BEFORE_RUN')),
    approval_status        TEXT    NOT NULL CHECK (approval_status IN (
        'NOT_REQUIRED', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED'
    )),
    approval_comment       TEXT,
    steps_json             TEXT    NOT NULL,
    step_checkpoints_json  TEXT,
    version                INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at             INTEGER NOT NULL,
    updated_at             INTEGER NOT NULL,
    decided_at             INTEGER,
    FOREIGN KEY (parent_run_id) REFERENCES chat_run(id) ON DELETE CASCADE
);

-- Lane 服务注册配置表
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
);

-- 任务级 Lane 工作区表
CREATE TABLE IF NOT EXISTS lane_workspace (
    lane_id              TEXT    PRIMARY KEY,
    plan_id              TEXT    NOT NULL,
    owner_user_id        TEXT    NOT NULL,
    lane_slug            TEXT    NOT NULL,
    slot                 INTEGER NOT NULL CHECK (slot >= 1),
    vibe_tag             TEXT    NOT NULL,
    status               TEXT    NOT NULL CHECK (status IN (
        'PROVISIONING', 'ACTIVE', 'INTEGRATING', 'RELEASING', 'RELEASED', 'FAILED_ROLLBACK'
    )),
    allocated_ports_json TEXT    NOT NULL DEFAULT '{}',
    error_message        TEXT,
    version              INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at           INTEGER NOT NULL,
    updated_at           INTEGER NOT NULL,
    released_at          INTEGER
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_lane_active_slot
    ON lane_workspace(slot)
    WHERE status IN ('PROVISIONING', 'ACTIVE', 'INTEGRATING', 'RELEASING');
CREATE UNIQUE INDEX IF NOT EXISTS uk_lane_active_tag
    ON lane_workspace(vibe_tag)
    WHERE status IN ('PROVISIONING', 'ACTIVE', 'INTEGRATING', 'RELEASING');
CREATE UNIQUE INDEX IF NOT EXISTS uk_lane_active_plan
    ON lane_workspace(plan_id)
    WHERE status IN ('PROVISIONING', 'ACTIVE', 'INTEGRATING', 'RELEASING');

-- Lane 仓级 Worktree 明细表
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
);

-- 状态机事件流投影表（单计划严格递增 seq，供 Last-Event-ID 断线回放）
CREATE TABLE IF NOT EXISTS orchestration_plan_event (
    plan_id      TEXT    NOT NULL,
    seq          INTEGER NOT NULL CHECK (seq > 0),
    event_type   TEXT    NOT NULL,
    payload_json TEXT    NOT NULL,
    created_at   INTEGER NOT NULL,
    PRIMARY KEY (plan_id, seq),
    FOREIGN KEY (plan_id) REFERENCES agent_orchestration_plan(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_plan_event_created
    ON orchestration_plan_event(created_at DESC);

-- 自定义声明式工作流蓝图表（可被主 Agent 通过 blueprint_id 实例化为编排计划）
CREATE TABLE IF NOT EXISTS agent_workflow_blueprint (
    blueprint_id        TEXT PRIMARY KEY,
    display_name        TEXT NOT NULL,
    description         TEXT NOT NULL DEFAULT '',
    version             TEXT NOT NULL DEFAULT '1.0',
    default_summary     TEXT NOT NULL DEFAULT '',
    steps_json          TEXT NOT NULL,
    created_at          INTEGER NOT NULL,
    updated_at          INTEGER NOT NULL
);
