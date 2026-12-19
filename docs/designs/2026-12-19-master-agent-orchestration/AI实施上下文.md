# AI 实施上下文

本文面向实施代理与技术评审，定义代码事实（E）、设计原则（P）、一致性与失败边界、SQLite 数据模型、跨模块端口签名、规则归属及 11 项受检契约。业务需求 R、已定决策 D 与开放问题 OQ 见 [业务流与决策.md](业务流与决策.md)，模型图见 [领域模型.md](领域模型.md)。

路径简写：
- `S/` = `src/main/java/com/example/agentweb/`
- `R/` = `src/main/resources/`
- `F/` = `frontend/`

## 1. 范围与跨仓归属

单仓 `agent-web` 全栈改造，不涉及跨仓契约联调。新增 `orchestration` 限界上下文严格遵循六边形四层包结构（`domain/orchestration`、`app/orchestration`、`infra/orchestration`、`interfaces/orchestration`），并最小增量扩展 `mode`、`subagent`、`runtime`、`chatrun`、`config` 及 `frontend` 模块。

## 2. 代码事实

取证基线：
- `agent-web`：本地分支 `feat/workbench-agent-baselines-m0-m1`（未配置远端上游跟踪分支），按本地 `HEAD` `21763df` 及当前工作区未提交的一期 `subagent` / Antigravity 改动取证。

| 编号 | 当前声明 | 证据 | 状态 |
| --- | --- | --- | --- |
| E1 | 角色定义、不可变发布版本与使用授权由 `SubAgentDefinition` 和 `SubAgentDraftConfig` 承载，当前无工作区访问分级字段 | `S/domain/subagent/SubAgentDefinition.java:22-140`, `S/domain/subagent/SubAgentDraftConfig.java:22-60` | 已核实 |
| E2 | 一期 `sub_agent_invocation` 表存在 `UNIQUE (run_id, agent_id)` 与外键绑定 `sub_agent_invocation_batch(run_id)`，不支持同角色同 Run 多次委派 | `R/schema.sql:611-647` | 已核实 |
| E3 | `SubAgentAwareChatRunLauncher` 在存在 batch 时跳过普通主 Agent，`SubAgentBatchRunCoordinator` 仅字符串拼接输出并调用 `completeSubAgentBatch` 终结父 Run | `S/app/subagent/SubAgentAwareChatRunLauncher.java:77-125`, `S/app/subagent/SubAgentBatchRunCoordinator.java:234-263` | 已核实 |
| E4 | `SubAgentExecutionPlanFactory` 透传父 `PromptPayload`、固定 `AgentType.CODEX` 且 `resumeId=null`；`RuntimeCommandFactory` 对所有子 Agent 硬编码 `--dangerously-bypass-approvals-and-sandbox` | `S/app/subagent/SubAgentExecutionPlanFactory.java:51-84`, `S/infra/runtime/RuntimeCommandFactory.java:116-124` | 已核实 |
| E5 | `commonRuntimeMonitorExecutor` 配置 `corePoolSize=2, maxPoolSize=4, queueCapacity=256`，每存活 CLI 进程占 1 条监控线程，并发达 3 进程即存在排队饥饿与死锁风险 | `S/config/runtime/CommonRuntimeConfiguration.java:145-156`, `S/infra/runtime/CliDialectProcessRunner.java:291-304` | 已核实 |
| E6 | `RuntimeCommandFactory.addMcpOverrides` 原生支持 Codex CLI `STREAMABLE_HTTP` MCP（`url`、`bearer_token_env_var`、`tool_timeout_sec`），但对外部 MCP 固定写 `default_tools_approval_mode="writes"` | `S/infra/runtime/RuntimeCommandFactory.java:208-264` | 已核实 |
| E7 | `AntigravityCapabilityStager.toServerNode` 对 `STREAMABLE_HTTP` 仅写 `serverUrl` 未传鉴权 Header；`AntigravityCliAgentRuntime.start` 当前拒绝 `subAgentBinding != null` | `S/infra/runtime/AntigravityCapabilityStager.java:107-125`, `S/infra/agentrun/AntigravityCliAgentRuntime.java:64-67` | 已核实 |
| E8 | `ChatMode` 在会话创建时冻结为 `ModeSnapshot` 并由 `ChatExecutionPlanProvider` 注入 `AgentExecutionPlan`；`ModeSnapshot.snapshotHash()` 以 `mode-snapshot@1` 为前缀 | `S/domain/mode/ChatMode.java:21-42`, `S/domain/mode/ModeSnapshot.java:35-61`, `:123-143`, `S/app/runtime/ChatExecutionPlanProvider.java:123-150` | 已核实 |
| E9 | 服务监听 `127.0.0.1:18092`，公网 Caddy 仅反代 `/api/*`；`SessionAuthFilter` 对非 `PublicPaths` 强制 Cookie 鉴权 | `R/application.yml:1-4`, `docs/public-deployment.md:42-61`, `S/infra/auth/SessionAuthFilter.java:39-56`, `S/infra/auth/PublicPaths.java:29-47` | 已核实 |
| E10 | `WorktreeAppService` 与 `Worktree` 已支持单仓/多仓私有 ref 隔离（`wt/<userSlug>/<branch>`）与安全回收不变量；`GitProcessEnvCustomizer.applyIdentityOnly` 仅注入提交身份不暴露 push 凭据 | `S/app/worktree/WorktreeAppService.java:78-103`, `:389-426`, `S/domain/worktree/Worktree.java:49-68`, `S/infra/git/GitProcessEnvCustomizer.java:60-77` | 已核实 |
| E11 | `SqliteInitializer` 按 `;` 切分 `schema.sql` 且启用 WAL + `busy_timeout=5000`；一期 `SubAgentBatchRunCoordinator.appendOutput` 逐片写库，高频并发存在锁竞争 | `S/infra/database/SqliteInitializer.java:26-41`, `S/app/subagent/SubAgentBatchRunCoordinator.java:85-101` | 已核实 |
| E12 | `ChatRunRecoveryService` 提供 `ChatRunRecoveryObserver` 扩展点；前端 `useResumableRun.ts` 已监听父 Run SSE 的 `sub_agent_*` 事件并渲染分段 | `S/app/chatrun/ChatRunRecoveryService.java:42`, `:231-241`, `F/js/composables/useResumableRun.ts:176-214`, `:309-324` | 已核实 |

未核实事项：目标环境 Codex CLI 对内置 MCP 免审批参数的具体键名及宿主机 Git 版本是否不低于 2.38（见 `OQ-1` 及 [发布阻断项.md](发布阻断项.md)）。

## 3. 做法与落点

### 3.p 设计原则

<!-- design-principles:start -->
| 编号 | 约束 | 原因 | 适用范围 | 检查方式 | 关联 |
| --- | --- | --- | --- | --- | --- |
| P1 | 新增 `orchestration` 严格分置 `domain/app/infra/interfaces`，`domain` 零外层依赖、`app` 零 `infra` 依赖，所有 `@Transactional` 与 `@Repository` 类禁止声明 `final` | 遵守仓库 DDD 六边形架构与 Spring 代理要求 | 全仓 `orchestration` 及扩展包 | 运行 `ArchitectureTest` 与 diff 检查 | R11、T16 |
| P2 | CLI stdout 监控线程改用 Java 21 虚拟线程（或排队容量为 0 的独立池），进程并发上限由独立 `OrchestrationCapacityGuard` 信号量强制约束 | 消除 `corePoolSize=2` 队列阻塞导致的主子进程死锁 | `config/runtime`、`app/orchestration` | 1 主 + 4 子并发流式输出压测 | R10、T3 |
| P3 | 并发写角色只能写入独立 Worktree，严禁直接写主工作区；合入必须经单仓互斥锁串行执行并先做无副作用冲突预检，冲突立即中止且绝不自动 `git push` | 保证多写手并发安全与主工作区干净 | `app/orchestration`、`infra/orchestration` | 双写冲突回归与合并审计检查 | R4、R7、D-02、T6、T7 |
| P4 | 委派 Worktree 私有 ref 严格限定 `wt-del/<userSlug>/<runShort>/<delShort>`，回收不变量由领域层校验，绝不删除真实业务分支或用户手工 `wt/<userSlug>/*` 分支 | 防止误删用户或团队真实代码分支 | `domain/orchestration`、`infra/orchestration` | 清理边界与多仓集成测试 | R4、T9 |
| P5 | 子角色进程严禁注入 `agent_orchestrator` MCP 与 Lease Token（`depth=1` 硬止步）；每次动态委派前实时重查 `SubAgentDefinition.isAvailableTo(userId)`；所有 `READ_ONLY` 角色强制走只读沙箱 | 阻止递归死循环、越权调用与沙箱穿透 | `infra/runtime`、`app/orchestration` | 命令参数断言、转发头拦截与撤权测试 | R2、R10、T4、T12、T13 |
| P6 | 长耗时 Git 命令与进程等待必须在 `@Transactional` 外执行；高频 `delegation_delta` 经内存批刷窗口（200ms / 4KB）合写；`schema.sql` 注释严禁含分号；`ModeSnapshot` 缺省 `orchestrationPolicy` 时 `snapshotHash()` 保持一期原值 | 避免 SQLite 锁竞争、启动脚本解析失败及存量哈希漂移 | `infra/database`、`app/orchestration`、`domain/mode` | 并发批刷测试、哈希兼容性单测 | R9、R11、T2、T16 |
<!-- design-principles:end -->

### 3.0 工程做法与理由

- **包布局与组件职责**（[P1]）：`domain/orchestration` 放 `AgentDelegation`、`DelegationStatus`、`DelegationWorktree`、`AgentDelegationRepository`；`app/orchestration` 放非 `final` 的 `OrchestrationAppService`、`DelegationExecutionService`、`DelegationIntegrationService`、`OrchestrationQueryService`、`DelegationEventBuffer` 及 `port/` 接口；`infra/orchestration` 放 SQLite 仓储、内存租约、Git Worktree 适配器、内部 MCP 过滤器与运行时注入器；`interfaces/orchestration` 放 `InternalOrchestrationMcpController` 与 `DelegationController`。
- **内部 MCP 三层防护**（[R10][E9]）：`InternalOrchestrationMcpFilter`（Order 1，早于 `SessionAuthFilter`）仅匹配 `/internal/mcp/orchestration`，强制 `remoteAddr` 为 loopback 地址且拒绝任何携带 `X-Forwarded-For` 或 `Forwarded` 头的请求，随后校验 `Authorization: Bearer <token>` 对应内存租约有效且未吊销。
- **Codex MCP 注入**（[R3][D-04][E6]）：`OrchestrationMcpRuntimeInjector` 仅在主 Agent 具备有效 `OrchestrationLease` 且 `depth=0` 时，向主 Agent 命令追加 `agent_orchestrator` `STREAMABLE_HTTP` 配置并仅经子进程环境变量传入 `AGENT_WEB_ORCH_TOKEN`，进程启动后立即擦除；对该内置服务覆写免审批模式（目标版本键名按 `OQ-1` 冒烟确认）。
- **沙箱与工作区解耦**（[R2][R4][E4]）：`SubAgentBinding` 增加 `workspaceAccess` 与可选 `workingDirOverride`；`RuntimeCommandFactory` 移除对子 Agent 硬编码的 `--dangerously-bypass-approvals-and-sandbox`，`READ_ONLY` 在非 bypass 模式下传 `--sandbox read-only`，`ISOLATED_WRITE` 传 `--sandbox workspace-write --cd <worktreePath>`。本机开发模式 `CODEX_SANDBOX_BYPASS=true` 时在 UI 与文档诚实提示 OS 不拦跨目录写。
- **Worktree 目录与 Git 降级**（[R4][R5][R7][D-03][E10][OQ-1]）：隔离目录放 `<runtime.temp-root>/delegation-worktrees/<runShort>/<delShort>/`（禁止嵌套 `.worktrees/`）。`include_dirty_baseline=true` 时调用 `git stash create` 取匿名 commit（不写 stash 栈、不改工作树）。冲突预检优先用 `git merge-tree --write-tree <mainHead> <delHead>`；若 Git < 2.38 则创建临时分离 HEAD worktree 试合并后清理。
- **自动快照与续聊**（[R6][R8][D-05][E10]）：写角色退出码为 0 后进入 `SNAPSHOTTING`，复用 `GitProcessEnvCustomizer.applyIdentityOnly`（无 push 凭据）对未提交改动执行 `git add -A && git commit` 到私有分支；续聊传 `resume_delegation_id` 时校验原委派已终结、`cleanup_status=ACTIVE` 且 `resume_id` 非空，直接复用其 Worktree 与 CLI `resumeId`。
- **级联取消与重启恢复**（[R9][E12]）：父 Run 停止时立即吊销 Lease，再向该 Run 全部活跃委派发送 `requestStop`。新增 `OrchestrationRecoveryObserver` 实现 `ChatRunRecoveryObserver`，重启时将 `PENDING`/`RUNNING`/`SNAPSHOTTING`/`CANCEL_REQUESTED` 全部置为 `INTERRUPTED` 并保留 `ACTIVE` Worktree。
- **沿用既有机制**：`SubAgentDefinition` 授权与发布版本沿用 [E1]；一期 `SubAgentAwareChatRunLauncher` 与 `sub_agent_invocation_batch` 仅在无编排模式或显式 `@mention` 批次时执行 [E3]；`ChatRun` 可恢复 SSE 与 `Last-Event-ID` 沿用现有事件存储 [E12]。

### 3.w 一致性与失败

| 写流程 | 事务边界 | 幂等键 | 并发控制 | 失败分类与处理 | 事后对账 | 关联 |
| --- | --- | --- | --- | --- | --- | --- |
| 发起委派 `spawn_role_agent` | 预校验与插入 `agent_delegation`（`PENDING`）为短事务；分配 Worktree 与启动进程在事务外完成；绑定句柄另起短事务 | 可选 `client_request_id`（同一父 Run 内防重试重复建单） | 父 Run 级锁校验并发/累计配额并预占信号量槽位 | 成功：返回 `delegationId` 与 `RUNNING`；被拒（撤权/预算/脏树）：不启动进程并返回原因；结果不明（进程启动后写句柄失败）：主动杀进程树并标 `FAILED` | 启动后定期核对内存活动进程与 DB `RUNNING` 行 | R2–R5、R10、T5、T13 |
| 批刷输出与状态终结 | 内存缓冲 200ms/4KB 后短事务批量 `UPDATE output_text` + `INSERT chat_run_event`；终态前先同步 flush | `delegationId` + 递增 `version` | `WHERE id=? AND version=?` 乐观锁；终态先提交者胜 | 成功：推进状态并写事件；被拒（已终态/陈旧版本）：忽略重复回调；结果不明（快照阶段超时或 I/O 中断）：标 `FAILED` 保留工作区供人工查看 | 重启恢复扫描所有非终态行转为 `INTERRUPTED` | R6、R9、P6、T14–T16 |
| 串行合入 `integrate_delegation` | Git 锁/预检/合入全程在事务外；成功后短事务更新 `integration_status` 并插入 `agent_delegation_merge_log` | `delegationId` + 目标仓 `headCommit`（已合入直接返回原记录） | 进程内按规范仓真实路径加 `ReentrantLock` | 成功：`INTEGRATED` 并记前后 commit；被拒（冲突/主仓脏）：预检阶段中止，主仓零改动，标 `CONFLICT` 返回冲突清单；结果不明（合入命令已改工作区但写库失败）：告警并由人工核对 `git log` 与工作区状态 | `agent_delegation_merge_log` 与主分支提交历史对账 | R7、D-02、P3、T6、T7 |
| 停止委派 / 停止父 Run | 内存吊销 Lease 与写 `CANCEL_REQUESTED`；进程树终止在事务外；确认退出后短事务写 `CANCELLED` | `delegationId`（终态重复停止返回当前状态） | 乐观锁防止覆盖已提交的 `SUCCEEDED` | 成功：终止进程树并标 `CANCELLED`；被拒（不存在或跨 Run）：返回不存在/无权；结果不明（强杀后进程状态难确认）：记录超时失败并告警 | 管理端与健康检查关注孤儿进程与过期 Worktree | R9、T14 |

### 3.x 数据模型

## 动态角色委派表

### contract-agent-delegation-table

新增表 `agent_delegation`（[R3][R4][R6][R8][R9][D-05]），承载父 Run 内主 Agent 动态发起的每次角色委派，不设 `UNIQUE(parent_run_id, agent_id)` 以允许同角色多次调用。

| 列 | 类型 | 可空 | 默认 | 说明 | 状态 |
| --- | --- | --- | --- | --- | --- |
| `id` | `TEXT` | 否 | 无 | 委派主键 UUID | 拟新增 |
| `parent_run_id` | `TEXT` | 否 | 无 | 所属父 `chat_run.id`，外键级联删除 | 拟新增 |
| `agent_id` | `TEXT` | 否 | 无 | 目标角色 `sub_agent_definition.id` | 拟新增 |
| `revision` | `INTEGER` | 否 | 无 | 冻结的角色发布版本号（>=1） | 拟新增 |
| `sequence_no` | `INTEGER` | 否 | 无 | 父 Run 内单调递增序号（>=1） | 拟新增 |
| `client_request_id` | `TEXT` | 是 | `NULL` | 可选幂等请求键，同父 Run 内唯一 | 拟新增 |
| `resumed_from_id` | `TEXT` | 是 | `NULL` | 续聊来源委派 ID | 拟新增 |
| `task_prompt` | `TEXT` | 否 | 无 | 主 Agent 下发的定制任务指令 | 拟新增 |
| `workspace_mode` | `TEXT` | 否 | 无 | 工作区模式：`READ_ONLY` 或 `ISOLATED_WRITE` | 拟新增 |
| `status` | `TEXT` | 否 | 无 | 生命周期状态枚举（含 `SNAPSHOTTING`、`INTERRUPTED`） | 拟新增 |
| `snapshot_json` | `TEXT` | 否 | 无 | 冻结的角色运行快照（无明文密钥） | 拟新增 |
| `runtime_handle_json` | `TEXT` | 是 | `NULL` | 运行时句柄 JSON | 拟新增 |
| `resume_id` | `TEXT` | 是 | `NULL` | CLI 返回的会话续接 ID | 拟新增 |
| `output_text` | `TEXT` | 否 | `''` | 累计输出文本（受最大长度限制） | 拟新增 |
| `worktree_json` | `TEXT` | 是 | `NULL` | 多仓隔离工作区条目与 diff 统计 JSON | 拟新增 |
| `integration_status` | `TEXT` | 否 | `'NONE'` | 合入状态：`NONE`/`UNMERGED`/`INTEGRATED`/`CONFLICT`/`DISCARDED` | 拟新增 |
| `cleanup_status` | `TEXT` | 否 | `'NONE'` | 清理状态：`NONE`/`ACTIVE`/`CLEANED`/`CLEANUP_FAILED` | 拟新增 |
| `failure_code` | `TEXT` | 是 | `NULL` | 内部/结构化失败码 | 拟新增 |
| `public_error` | `TEXT` | 是 | `NULL` | 面向前端与主 Agent 的安全错误文案 | 拟新增 |
| `version` | `INTEGER` | 否 | `0` | 乐观锁版本号（>=0） | 拟新增 |
| `created_at` | `INTEGER` | 否 | 无 | 创建时间（epoch millis） | 拟新增 |
| `started_at` | `INTEGER` | 是 | `NULL` | 进程启动时间（epoch millis） | 拟新增 |
| `finished_at` | `INTEGER` | 是 | `NULL` | 终态时间（epoch millis） | 拟新增 |

```sql
CREATE TABLE IF NOT EXISTS agent_delegation (
    -- 委派主键 UUID
    id                  TEXT PRIMARY KEY,
    -- 所属父 chat_run.id，级联删除
    parent_run_id       TEXT NOT NULL,
    -- 目标角色 ID
    agent_id            TEXT NOT NULL,
    -- 冻结的角色发布版本号
    revision            INTEGER NOT NULL CHECK (revision > 0),
    -- 父 Run 内单调递增序号
    sequence_no         INTEGER NOT NULL CHECK (sequence_no > 0),
    -- 可选幂等键，防重试重复建单
    client_request_id   TEXT,
    -- 续聊来源委派 ID，非续聊为 NULL
    resumed_from_id     TEXT,
    -- 主 Agent 下发的定制任务指令
    task_prompt         TEXT NOT NULL,
    -- 工作区模式：READ_ONLY 或 ISOLATED_WRITE
    workspace_mode      TEXT NOT NULL CHECK (workspace_mode IN ('READ_ONLY', 'ISOLATED_WRITE')),
    -- 委派生命周期状态
    status              TEXT NOT NULL CHECK (status IN (
        'PENDING', 'RUNNING', 'SNAPSHOTTING', 'CANCEL_REQUESTED',
        'SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED'
    )),
    -- 冻结的角色运行快照 JSON，不含明文密钥
    snapshot_json       TEXT NOT NULL,
    -- 公共运行时句柄 JSON，未启动为 NULL
    runtime_handle_json TEXT,
    -- CLI 返回的续聊会话 ID，可空
    resume_id           TEXT,
    -- 累计输出文本
    output_text         TEXT NOT NULL DEFAULT '',
    -- 隔离工作区条目与 diff 统计 JSON，只读委派为 NULL
    worktree_json       TEXT,
    -- 合入状态：NONE / UNMERGED / INTEGRATED / CONFLICT / DISCARDED
    integration_status  TEXT NOT NULL DEFAULT 'NONE' CHECK (integration_status IN (
        'NONE', 'UNMERGED', 'INTEGRATED', 'CONFLICT', 'DISCARDED'
    )),
    -- 工作区清理状态：NONE / ACTIVE / CLEANED / CLEANUP_FAILED
    cleanup_status      TEXT NOT NULL DEFAULT 'NONE' CHECK (cleanup_status IN (
        'NONE', 'ACTIVE', 'CLEANED', 'CLEANUP_FAILED'
    )),
    -- 结构化失败码，成功为 NULL
    failure_code        TEXT,
    -- 对外安全错误摘要，成功为 NULL
    public_error        TEXT,
    -- 乐观锁版本号
    version             INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
    -- 创建时间戳（毫秒）
    created_at          INTEGER NOT NULL,
    -- 进程启动时间戳（毫秒）
    started_at          INTEGER,
    -- 终态时间戳（毫秒）
    finished_at         INTEGER,
    UNIQUE (parent_run_id, sequence_no),
    FOREIGN KEY (parent_run_id) REFERENCES chat_run(id) ON DELETE CASCADE,
    FOREIGN KEY (agent_id, revision) REFERENCES sub_agent_revision(agent_id, revision)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_delegation_req
    ON agent_delegation(parent_run_id, client_request_id)
    WHERE client_request_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_agent_delegation_parent_status
    ON agent_delegation(parent_run_id, status);
```

#### 存量处理

纯新建表，无存量数据需要迁移或回填。

#### 回滚

关闭编排开关并确认无新版本实例写入后，可保留空表直接回退旧版本；若需彻底清理，先备份后执行 `DROP TABLE IF EXISTS agent_delegation;`（注意删除前确认无未合入工作区需要人工追溯）。

## 委派代码合入审计表

### contract-agent-delegation-merge-log-table

新增表 `agent_delegation_merge_log`（[R7][D-02]），记录每次合入预检与合入结果，供排障和人工回滚追溯。

| 列 | 类型 | 可空 | 默认 | 说明 | 状态 |
| --- | --- | --- | --- | --- | --- |
| `id` | `TEXT` | 否 | 无 | 审计主键 UUID | 拟新增 |
| `delegation_id` | `TEXT` | 否 | 无 | 关联 `agent_delegation.id` | 拟新增 |
| `repo_rel_path` | `TEXT` | 否 | 无 | 相对工作区的仓库路径（单仓为 `.`） | 拟新增 |
| `strategy` | `TEXT` | 否 | 无 | 合入策略：`MERGE_NO_FF` 或 `SQUASH_COMMIT` | 拟新增 |
| `before_commit` | `TEXT` | 否 | 无 | 合入前主分支 HEAD commit | 拟新增 |
| `after_commit` | `TEXT` | 是 | `NULL` | 合入后主分支 HEAD commit（冲突或中止为 NULL） | 拟新增 |
| `outcome` | `TEXT` | 否 | 无 | 结果：`INTEGRATED`、`CONFLICT`、`REJECTED`、`FAILED` | 拟新增 |
| `conflict_files_json` | `TEXT` | 是 | `NULL` | 冲突文件清单与摘要 JSON | 拟新增 |
| `created_at` | `INTEGER` | 否 | 无 | 记录时间（epoch millis） | 拟新增 |

```sql
CREATE TABLE IF NOT EXISTS agent_delegation_merge_log (
    -- 审计记录主键 UUID
    id                  TEXT PRIMARY KEY,
    -- 关联动态委派主键
    delegation_id       TEXT NOT NULL,
    -- 相对工作区的仓库路径，单仓为 '.'
    repo_rel_path       TEXT NOT NULL,
    -- 合入策略：MERGE_NO_FF 或 SQUASH_COMMIT
    strategy            TEXT NOT NULL CHECK (strategy IN ('MERGE_NO_FF', 'SQUASH_COMMIT')),
    -- 合入前主工作分支 commit 哈希
    before_commit       TEXT NOT NULL,
    -- 合入后主工作分支 commit 哈希，未合入为 NULL
    after_commit        TEXT,
    -- 合入结果：INTEGRATED / CONFLICT / REJECTED / FAILED
    outcome             TEXT NOT NULL CHECK (outcome IN ('INTEGRATED', 'CONFLICT', 'REJECTED', 'FAILED')),
    -- 冲突文件列表及摘要 JSON，无冲突为 NULL
    conflict_files_json TEXT,
    -- 记录生成时间戳（毫秒）
    created_at          INTEGER NOT NULL,
    FOREIGN KEY (delegation_id) REFERENCES agent_delegation(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_delegation_merge_log_del
    ON agent_delegation_merge_log(delegation_id, created_at);
```

#### 存量处理

纯新建表，无存量迁移。

#### 回滚

旧版本不读取此表；需要回滚时保留审计数据即可，彻底移除时执行 `DROP TABLE IF EXISTS agent_delegation_merge_log;`。

## 模式表新增编排策略列

### contract-chat-mode-orchestration-column

变更既有表 `chat_mode`（[R1][D-01][E8]），通过 `SqliteInitializer` 幂等追加可空列 `orchestration_policy_json`。

| 列 | 类型 | 可空 | 默认 | 说明 | 状态 |
| --- | --- | --- | --- | --- | --- |
| `id` | `TEXT` | 否 | 无 | 模式主键，既有 | 现状 |
| `orchestration_policy_json` | `TEXT` | 是 | `NULL` | 编排策略 JSON；`NULL` 表示关闭主 Agent 编排 | 拟新增 |

```sql
ALTER TABLE chat_mode ADD COLUMN orchestration_policy_json TEXT;
```

#### 存量处理

存量模式行该列为 `NULL`，按未开启编排处理；`ModeSnapshot.snapshotHash()` 在策略为空时跳过拼接，与一期哈希完全一致（[P6]）。

#### 回滚

SQLite 回退旧版本时忽略新增可空列即可，无需执行删列操作；存量行不受影响。

### 3.y 接口签名草图

跨模块端口位于 `app/orchestration/port/`（严格匹配 `ArchitectureTest` A2/A4）：

- `OrchestrationLeasePort`：`issue(parentRunId, userId, sessionId, workingDir, policy) -> IssuedLease`（返回一次性明文 Token 与摘要，明文仅用于子进程环境注入）、`verify(bearerToken) -> Optional<OrchestrationLease>`、`revokeByRun(parentRunId)`。
- `DelegationWorktreePort`：`allocate(userId, workingDir, runId, delegationId, targetRepos, includeDirtyBaseline) -> DelegationWorktree`、`snapshot(userId, delegationWorktree, commitMessage) -> DelegationWorktree`（含 `diffStat` 与变更文件）、`diffDetail(delegationWorktree, repoRelPath, filePath, maxBytes) -> DelegationDiffDetail`、`integrate(userId, workingDir, delegationWorktree, strategy) -> IntegrationOutcome`、`cleanup(userId, workingDir, delegationWorktree) -> CleanupOutcome`。
- `AgentDelegationRepository`（位于 `domain/orchestration/`）：`save(delegation)`、`findById(id)`、`findByParentRunId(parentRunId)`、`findByClientRequestId(parentRunId, reqId)`、`findAllNonTerminal()`、`update(delegation)`、`recordMergeLog(entry)`。

### 3.z 规则归属表

| 规则 | 来源 | 模块 | 层 | 分层依据 | 状态 |
| --- | --- | --- | --- | --- | --- |
| 编排策略上限校验（并发 1–6、累计 1–30、允许策略枚举） | [R1][D-01] | `mode` | domain 值对象 | AGENTS.md domain「不变量与业务规则」 | 拟新增 |
| 委派状态机、续聊前提与终态不可逆 | [R3][R8][D-05] | `orchestration` | domain 聚合 | 同上 | 拟新增 |
| 私有分支命名空间 `wt-del/<userSlug>/` 回收守卫 | [R4][P4] | `orchestration` | domain 值对象 | 同上；参照既有 `Worktree.requireRemovable` [E10] | 拟新增 |
| 角色分级 `READ_ONLY` / `ISOLATED_WRITE` / `INHERIT_YOLO` 默认兼容与授权判定 | [R2][R11] | `subagent` | domain 聚合/值对象 | 同上；延续 `SubAgentDefinition.isAvailableTo` [E1] | 拟修改 |
| 动态委派配额预占、撤权复核、工作区分配与进程编排 | [R2][R3][R10] | `orchestration` | app | AGENTS.md app「用例编排与事务边界」 | 拟新增 |
| 单仓串行合入锁、无副作用冲突预检与仅身份自动提交 | [R5][R6][R7][D-02][D-03] | `orchestration` | infra（适配器）+ app（顺序编排） | infra 执行 Git 命令与锁，不作业务授权判断 | 拟新增 |
| 内部 MCP loopback + 禁转发头 + Bearer 租约鉴权 | [R10][E9] | `orchestration` | infra 过滤器 | 协议与安全边界过滤 | 拟新增 |

## 4. 契约

## 内置编排 MCP 协议端点

### contract-internal-orchestration-mcp

`POST /internal/mcp/orchestration`（拟新增）[R3][R4][R5][R6][R7][R8][R10][D-04]；协议为 JSON-RPC 2.0 Streamable HTTP，仅允许 `127.0.0.1`/`::1` 来源、无 `X-Forwarded-For`/`Forwarded` 请求头，且须携带有效 `Authorization: Bearer <leaseToken>`。

暴露 7 个工具：`list_role_agents`、`spawn_role_agent`、`wait_delegations`、`get_delegation_detail`、`stop_delegation`、`integrate_delegation`、`cleanup_delegation_worktree`。

#### 请求字段

| 字段 | 类型 | 必填 | 缺省 | 语义 / 校验 | 来源 |
| --- | --- | --- | --- | --- | --- |
| `jsonrpc` | string | 是 | 无 | 固定 `"2.0"` | 拟新增 |
| `id` | string / number | 否 | 无 | JSON-RPC 请求标识 | 拟新增 |
| `method` | string | 是 | 无 | `initialize`、`tools/list` 或 `tools/call` | 拟新增 |
| `params.name` | string | 条件 | 无 | `tools/call` 时必填，限定上述 7 个工具名之一 | 拟新增 |
| `params.arguments` | object | 否 | `{}` | 工具入参：`spawn_role_agent` 含 `mention_name`、`task_prompt`、可选 `target_repos`、`include_dirty_baseline`（默认 `false`）、`resume_delegation_id`、`client_request_id`；`wait_delegations` 含 `delegation_ids`、`mode`（`ANY`/`ALL`）、`timeout_seconds`（默认 45，上限 120）；`integrate_delegation` 含 `delegation_id`、可选 `strategy` | 拟新增 |

#### 响应字段

| 字段 | 类型 | 可空 | 语义 | 来源 |
| --- | --- | --- | --- | --- |
| `jsonrpc` | string | 否 | 固定 `"2.0"` | 拟新增 |
| `id` | string / number | 是 | 回显请求标识 | 拟新增 |
| `result.content` | array | 是 | MCP 标准内容块，JSON 序列化工具结果（如 `delegationId`、`status`、`worktreeRefs`、`diffStat`、`conflictFiles`、`budgetRemaining`） | 拟新增 |
| `result.isError` | boolean | 是 | 业务拒绝（撤权、预算触顶、脏工作树、合并冲突）置 `true` 并附结构化错误码与提示 | 拟新增 |

#### 兼容

全新内部路径，不在 `/api/*` 下，不进入公网 Caddy 反代，不影响既有 Cookie 鉴权 API。非 loopback 或带转发头返回 HTTP 403；无效/过期/已吊销 Token 返回 HTTP 401。

## 查询父 Run 动态委派列表与详情

### contract-list-run-delegations

`GET /api/chat/runs/{runId}/delegations`（拟新增）[R9]；HTTP/JSON，沿用既有登录会话 Cookie 与 `runId` 归属权校验。

#### 请求字段

| 字段 | 类型 | 必填 | 缺省 | 语义 / 校验 | 来源 |
| --- | --- | --- | --- | --- | --- |
| `runId` | path string | 是 | 无 | 父 `ChatRun` ID；非本人会话统一按不存在拒绝 | 拟新增 |

#### 响应字段

| 字段 | 类型 | 可空 | 语义 | 来源 |
| --- | --- | --- | --- | --- |
| `delegationId` | string | 否 | 委派 ID（数组项字段） | 拟新增 |
| `agentId` / `mentionName` / `displayName` / `revision` | string / number | 否 | 冻结的角色身份与版本 | 拟新增 |
| `sequenceNo` | number | 否 | 父 Run 内顺序号 | 拟新增 |
| `resumedFromId` | string | 是 | 若为续聊则指向源委派 ID | 拟新增 |
| `workspaceMode` | string | 否 | `READ_ONLY` 或 `ISOLATED_WRITE` | 拟新增 |
| `status` | string | 否 | 当前委派状态 | 拟新增 |
| `output` | string | 否 | 累计输出文本 | 拟新增 |
| `worktree` | object | 是 | 隔离仓库条目、私有分支、变更文件数与 `diffStat` | 拟新增 |
| `integrationStatus` / `cleanupStatus` | string | 否 | 合入与清理状态 | 拟新增 |
| `failureCode` / `publicError` | string | 是 | 失败摘要 | 拟新增 |

#### 兼容

全新接口，不影响既有 `/api/chat/runs/{runId}/invocations`。

## 停止单个动态委派

### contract-stop-delegation

`POST /api/chat/runs/{runId}/delegations/{delegationId}/stop`（拟新增）[R9]；HTTP/JSON，返回 HTTP 202，沿用会话归属权校验。

#### 请求字段

无字段（仅路径参数 `runId` 与 `delegationId`）。

#### 响应字段

| 字段 | 类型 | 可空 | 语义 | 来源 |
| --- | --- | --- | --- | --- |
| `delegationId` | string | 否 | 委派 ID | 拟新增 |
| `status` | string | 否 | 更新后的委派状态（`CANCEL_REQUESTED` / `CANCELLED` 或已达终态） | 拟新增 |

#### 兼容

全新接口；重复停止已终结委派幂等返回当前状态。

## 人工触发合入或清理隔离工作区

### contract-manual-delegation-worktree-action

`POST /api/chat/runs/{runId}/delegations/{delegationId}/worktree/{action}`（拟新增）[R7][R9][D-02]；HTTP/JSON，沿用会话归属权校验。

#### 请求字段

| 字段 | 类型 | 必填 | 缺省 | 语义 / 校验 | 来源 |
| --- | --- | --- | --- | --- | --- |
| `action` | path string | 是 | 无 | 仅允许 `integrate` 或 `cleanup` | 拟新增 |
| `strategy` | string | 否 | 模式默认策略 | `integrate` 时可选 `MERGE_NO_FF` 或 `SQUASH_COMMIT` | 拟新增 |

#### 响应字段

| 字段 | 类型 | 可空 | 语义 | 来源 |
| --- | --- | --- | --- | --- |
| `delegationId` | string | 否 | 委派 ID | 拟新增 |
| `integrationStatus` | string | 否 | 操作后合入状态 | 拟新增 |
| `cleanupStatus` | string | 否 | 操作后清理状态 | 拟新增 |
| `conflictFiles` | array | 是 | 冲突时返回冲突文件与摘要 | 拟新增 |
| `message` | string | 是 | 安全操作结果说明 | 拟新增 |

#### 兼容

全新接口；`integrate` 与主 Agent MCP 共享同一单仓互斥锁与无副作用预检逻辑。

## 父 ChatRun 协作委派 SSE 事件族

### contract-delegation-sse-events

父 `ChatRun` SSE 事件流（拟新增事件名）[R9]；沿用 `GET /api/chat/runs/{runId}/events`、`Last-Event-ID` 续传与 `chat_run_event` 存储 [E12]。新增 5 个事件名：`delegation_created`、`delegation_status`、`delegation_delta`、`delegation_result`、`delegation_integrated`。

#### 请求字段

无字段（服务端单向推送，沿用既有 `Last-Event-ID` / `after` 游标机制）。

#### 响应字段

| 字段 | 类型 | 可空 | 语义 | 来源 |
| --- | --- | --- | --- | --- |
| `delegationId` | string | 否 | 委派标识 | 拟新增 |
| `mentionName` / `displayName` / `revision` | string / number | 否 | 角色展示信息 | 拟新增 |
| `workspaceMode` / `status` | string | 否 | 工作区模式与最新状态 | 拟新增 |
| `text` | string | 是 | 仅 `delegation_delta` 携带批刷增量文本 | 拟新增 |
| `output` / `worktree` | string / object | 是 | `delegation_result` 携带完整结果与 diff 统计 | 拟新增 |
| `integrationStatus` / `conflictFiles` | string / array | 是 | `delegation_integrated` 携带合入结果或冲突文件清单 | 拟新增 |

#### 兼容

与现有 `sub_agent_*` 事件名正交不冲突；未消费新事件的旧前端标签页安全忽略未知事件名。

## 聊天流角色协作任务卡片

### contract-delegation-ui-card

前端聊天流组件 `delegation_card`（拟新增）[R9]；在开启编排的对话流中按 `delegationId` 聚合展示主 Agent 派发的每个角色任务。

#### 请求字段

无字段（由 SSE 事件族及 `GET /api/chat/runs/{runId}/delegations` 驱动渲染）。

#### 响应字段

| 字段 | 类型 | 可空 | 语义 | 来源 |
| --- | --- | --- | --- | --- |
| `statusBadge` | string | 否 | 展示运行、快照中、成功、失败、已取消、已中断状态 | 拟新增 |
| `workspaceChip` | string | 否 | 标示只读或隔离写及私有分支短名 | 拟新增 |
| `outputPreview` | string | 否 | 可折叠实时输出区域 | 拟新增 |
| `diffSummary` | object | 是 | 变更文件数、增删行数 | 拟新增 |
| `actions` | array | 否 | 运行中展示「停止」；未合入/冲突时展示「合入」「丢弃工作区」 | 拟新增 |

#### 兼容

普通会话与一期手动 `@` 分段沿用原渲染组件，不受新卡片影响。

## 模式表编排策略接口变更

### contract-mode-orchestration-api

变更既有接口 `POST /api/modes`、`PUT /api/modes/{id}`（及对应列表/详情响应）[R1][D-01][E8]；沿用现有鉴权与错误信封。

#### 请求字段

| 字段 | 类型 | 必填 | 缺省 | 语义 / 校验 | 来源 |
| --- | --- | --- | --- | --- | --- |
| `orchestrationPolicy` | object | 否 | `null`（关闭编排） | 含 `enabled`、`roleScopeMode`（`ALL_GRANTED`/`ALLOW_LIST`）、`allowedAgentIds`、`maxConcurrentDelegations`（1–6，默认 3）、`maxTotalDelegations`（1–30，默认 12）、`maxDelegationTimeoutSeconds`（默认 900）、`integrationMode`（`AUTO_INTEGRATE_NO_PUSH`/`MANUAL_REVIEW`，默认前者） | 拟新增 |

#### 响应字段

| 字段 | 类型 | 可空 | 语义 | 来源 |
| --- | --- | --- | --- | --- |
| `orchestrationPolicy` | object | 是 | 回显已保存的编排策略；未配置返回 `null` | 拟新增 |

#### 兼容

完全向后兼容；旧前端或接口调用方省略 `orchestrationPolicy` 时保持普通模式语义不变。

## 子 Agent 工作区访问分级接口变更

### contract-sub-agent-workspace-access-api

变更既有接口 `POST /api/admin/sub-agents`、`PUT /api/admin/sub-agents/{id}/draft` 及用户目录 `GET /api/sub-agents`（[R2][R11][E1]）；沿用现有管理员与登录鉴权。

#### 请求字段

| 字段 | 类型 | 必填 | 缺省 | 语义 / 校验 | 来源 |
| --- | --- | --- | --- | --- | --- |
| `workspaceAccess` | string | 否 | `INHERIT_YOLO` | 枚举：`READ_ONLY`、`ISOLATED_WRITE`、`INHERIT_YOLO` | 拟新增 |

#### 响应字段

| 字段 | 类型 | 可空 | 语义 | 来源 |
| --- | --- | --- | --- | --- |
| `workspaceAccess` | string | 否 | 生效的工作区访问分级；存量记录缺省返回 `INHERIT_YOLO` | 拟新增 |

#### 兼容

存量角色草稿和发布快照缺少该字段时反序列化回退为 `INHERIT_YOLO`，不破坏一期历史版本哈希校验。

## 5. 验收入口

- 完整覆盖矩阵与 T1–T20 验收场景见 [验收方案.md](验收方案.md)。
- 领域结构与状态流转图见 [领域模型.md](领域模型.md)。
- 交付单元与 T→U 执行归属见 [实施计划.md](实施计划.md)。
