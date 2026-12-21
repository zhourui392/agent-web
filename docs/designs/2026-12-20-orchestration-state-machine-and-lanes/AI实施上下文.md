# 后端状态机编排与原生 Lane 并行隔离 · AI 实施上下文

> 领域模型见 [领域模型.md](领域模型.md)，契约索引见 [契约清单.md](契约清单.md)。

取证基线：
- `agent-web`：本地 `feat/workbench-agent-baselines-m0-m1` 与远端一致（`0 0`），按 `feat/workbench-agent-baselines-m0-m1` `b68c535` 取证（含当前工作树未提交的编排与可扩展性改动）。

路径简写：`AW/` = `/Users/vv/study/agent-web/`；`AFW/` = `/Users/vv/workspace/ai-flow-workspace/`。

## 1. 范围与跨仓归属

本次改造仅在 `agent-web` 单仓实施（Java 21 Spring Boot + SQLite + Vue 3 MPA 前端）。对 `ai-flow-workspace` 的 `services.json` 仅做只读格式导入兼容，不修改任何外部业务仓代码。

## 2. 代码事实

扫描范围：`agent-web` 既有 `orchestration` 域/应用/基础/接口层、`schema.sql` 与 `ai-flow-workspace` 的 `vv-run` 槽位实现。

| 编号 | 当前声明 | 证据 | 状态 |
| --- | --- | --- | --- |
| E1 | `agent_orchestration_plan` 当前以 `parent_run_id` 为主键且外键绑定 `chat_run(id)` | `AW/src/main/resources/schema.sql:721`、`AW/src/main/resources/schema.sql:736` | 已核实 |
| E2 | `OrchestrationLease` 强绑定 `parentRunId`、`sessionId` 与 `parentPlan`，随主 Run 结束失效 | `AW/src/main/java/com/example/agentweb/app/orchestration/OrchestrationLease.java:20` | 已核实 |
| E3 | `agent_delegation` 当前要求 `parent_run_id NOT NULL` 并设 `UNIQUE (parent_run_id, sequence_no)` | `AW/src/main/resources/schema.sql:653`、`AW/src/main/resources/schema.sql:690` | 已核实 |
| E4 | `GitDelegationWorktreeAdapter` 仅按单委派创建临时 worktree，无槽位端口与 `vibe-tag` | `AW/src/main/java/com/example/agentweb/infra/orchestration/GitDelegationWorktreeAdapter.java:45` | 已核实 |
| E5 | `OrchestrationPlanAdvancer` 仅自动派发 `READ_ONLY` 步骤，不自动派发写步骤与人工门禁 | `AW/src/main/java/com/example/agentweb/app/orchestration/OrchestrationPlanAdvancer.java:37` | 已核实 |
| E6 | `OrchestrationPlanCoordinator` 内存等待上限为 120 秒，无法跨小时挂起 | `AW/src/main/java/com/example/agentweb/app/orchestration/OrchestrationPlanCoordinator.java:28` | 已核实 |
| E7 | `DelegationWorktreeIntegrator` 当前以主工作目录为合入目标，并行任务易互相踩脏 | `AW/src/main/java/com/example/agentweb/infra/orchestration/DelegationWorktreeIntegrator.java:49` | 已核实 |
| E8 | 全库仅 `agent_delegation_merge_log` 含外键引用 `agent_delegation(id)`，无表引用 `agent_orchestration_plan` | `AW/src/main/resources/schema.sql:714` | 已核实 |
| E9 | `presets.json` 已预置 10 个 AI Flow 角色（勘察、设计、审方案、编码、审代码、验证、归档等） | `AW/src/main/resources/workflow-presets/ai-flow/presets.json:5` | 已核实 |
| E10 | `OrchestrationHookChain` 已支持文件范围守卫、命令审计与测试门禁拦截 | `AW/src/main/java/com/example/agentweb/app/orchestration/hook/OrchestrationHookChain.java:59` | 已核实 |
| E11 | `OrchestrationCapacityGuard` 已提供宿主机级 `Semaphore` 并发子进程槽位保护 | `AW/src/main/java/com/example/agentweb/app/orchestration/OrchestrationCapacityGuard.java:15` | 已核实 |
| E12 | `vv-run` 端口公式为 `portBase + slot * 10`，最小空闲槽位从 1 开始并渲染 `{tag}/{port}/{port:<serviceId>}` | `AFW/tools/vv-devtools/src/vv_devtools/runner/lane.py:34`、`AFW/tools/vv-devtools/src/vv_devtools/runner/lane.py:84` | 已核实 |

## 3. 做法与落点

### 3.p 设计原则

<!-- design-principles:start -->
| 编号 | 约束 | 原因 | 适用范围 | 检查方式 | 关联 |
| --- | --- | --- | --- | --- | --- |
| P1 | 领域状态机、槽位公式与不变量归属 `domain/`，零 Spring/JDBC/外部依赖 | 保持 `ArchitectureTest` 四层边界与纯单测速度 | `domain/orchestration`、`domain/lane` | `ArchitectureTest` + 领域纯单测 | D-01、T1 |
| P2 | Git 命令、CLI 子进程与网络探活严禁包裹在 SQLite 事务内 | 避免长耗时操作触发 `SQLITE_BUSY` 锁死全局写入 | `app/orchestration`、`app/lane`、`infra/lane` | 代码评审 + 并发集成测试 | D-02、T3 |
| P3 | Lane 分配遵循“先写库占槽位与 tag → 再探活端口与建 worktree → 失败必回滚释放” | 防止并发撞槽位和失败残留半成品目录/分支 | `LaneProvisionerService` | 故障注入集成测试 | D-02、T4 |
| P4 | 单元写树只合回 Lane 集成分支，绝不直碰主工作区；全局严禁任何 `git push` | 保证多任务并行隔离与远端发布可控 | `GitLaneWorktreeAdapter`、`DelegationWorktreeIntegrator` | 真实 Git 集成测试 | D-06、T14 |
| P5 | 只读阶段判决通过 stdout 围栏 JSON 解析并由后端校验写盘，格式非法最多自动纠偏 1 次 | 维持 `SandboxMode.READ_ONLY` 安全边界且不因格式抖动崩流程 | `WorkflowVerdictParser`、`WorkflowStageRunner` | 解析单测 + 纠偏测试 | D-04、T8 |
| P6 | 所有新建与改动 Java 文件遵守 `≤ 500` 行、方法 `≤ 50` 行、无通配符导入 | 延续仓库代码风格与可维护性约束 | 全部新增与修改 Java 类 | 静态检查 + 代码评审 | D-01 |
<!-- design-principles:end -->

### 3.0 工程做法与理由

- **[R1][D-01] 后端状态机驱动循环**：新增 `WorkflowStateMachineEngine`，在事务提交后通过虚拟线程异步派发阶段动作；每次迁移前均以 `version` 乐观锁抢占迁移权，确保重启扫描与用户点击并发时不会双派子 Run。
- **[R1][D-01] 解耦执行计划工厂**：从 `DelegationExecutionPlanFactory` 抽离中立入参 `DelegationLaunchContext`（承载 `ownerId`、`planId`、`workingDir`、`runtimeLimits`、`workspaceMode`），`LEGACY_MCP` 由 `OrchestrationLease` 适配转换，`STATE_MACHINE` 直接组装，不再伪造内存租约。
- **[R2–R9][D-04] 8 套结构化阶段判决 Schema**：只读阶段提示词统一要求末尾输出 `workflow-verdict-json` 围栏块，涵盖 `clarify`、`research`、`design`、`design-review`、`split-tasks`、`code-review`、`verifier`、`report`；后端使用 Jackson 严格校验必填字段，写入 `data/orchestration/plans/<planId>/artifacts/` 并登记摘要 SHA-256。
- **[R6][D-02] 原生 Lane 槽位与模板渲染**：`slot` 从 1 起取 `lane_workspace` 非终态集合的最小空闲正整数；校验同一启用服务群内 `portBase % 10` 冲突提示；通过 Java loopback `ServerSocket` 预检拟分配端口；模板渲染顺序为 `{tag}` → `{port:<serviceId>}` → `{port}`，缺席引用的键自动跳过；前端 `.env` 采用同 key 覆盖、保留旧 key 的合并写入策略。
- **[R8][D-08] 确定性命令执行器**：`WorkflowCommandRunner` 在 Lane worktree 目录内执行 `l0Checks`/`l1Checks`/`l2Checks`（强制白名单 cwd、注入 Lane `shellEnv`、超时终止整棵进程树、尾部截断保存输出）；L0/L1 受 `BuildVerificationSemaphore`（默认并发 2，可配 `agent.orchestration.max-concurrent-builds`）约束，L2 额外获取 `L2SharedEnvironmentLock`（按 `envKey` 公平 FIFO）。
- **[R11][D-09] 重启恢复对账器**：启动完成事件触发 `WorkflowRecoveryRunner` 扫描非终态 `STATE_MACHINE` 计划。若处于 `CLARIFYING`/`RESEARCHING`/`DESIGNING`/`DESIGN_VERIFYING`/`SPLITTING_TASKS`/`REPORTING` 等只读阶段，重置活跃孤儿委派并安全重派；若处于 `PROVISIONING_LANE`/`EXECUTING_UNITS`/`TESTING_VERIFYING` 等有副作用阶段，保留 Lane/二级写树现场并迁移至 `NEEDS_INTERVENTION` 等待人工确认。
- **[R10][D-03] 跨任务文件足迹冲突预警**：在 `DESIGN_VERIFYING` 通过和 `PROVISIONING_LANE` 前，比对当前计划预计修改的 `fileScope` 与所有非终态 `LaneWorkspace` 对应计划的 `fileScope`；若存在 glob/前缀重叠，写入 `conflictWarnings` 并随 SSE 推送给审批卡与详情页（`OQ-2` 未决前默认强预警、不强制阻塞）。

### 3.w 一致性与失败

| 写流程 | 事务边界 | 幂等键 | 并发控制 | 失败分类与处理 | 事后对账 | 关联 |
| --- | --- | --- | --- | --- | --- | --- |
| 创建交付任务 | 单事务写 `agent_orchestration_plan` + 初始事件 | `owner_user_id + client_request_id` 唯一索引 | 唯一键防重；提交后异步唤醒状态机 | 成功：201 返回 `CREATED` 并投递首阶段；被拒：参数/权限非法返回 400/403；结果不明：客户端持同一幂等键重试 | 定时扫描滞留 `CREATED` 超 60s 的任务补触发 | R1、T7、T20 |
| 状态机阶段迁移 | 单事务更新 `workflow_state`/`version` + 追加事件 | `(plan_id, state, attempt_no)` 推导 `client_request_id` | `WHERE id=? AND version=?` 乐观锁 | 成功：提交后异步启动下阶段；被拒：乐观锁 0 行放弃本次推进；结果不明：不盲目推进，交恢复对账 | 重启扫描 `WorkflowRecoveryRunner` 对账 | R11、T1、T18 |
| 提交澄清/审批/恢复 | 单事务校验状态、更新答复/审批与状态 + 追加事件 | `plan_id + expected_version` | 乐观锁；非目标挂起态返回 409 | 成功：唤醒状态机；被拒：状态已变/非属主返回 409/403；结果不明：查询任务详情确认当前状态 | SSE 断线按 `Last-Event-ID` 回放 | R2、R4、T9、T20 |
| Lane 分配与初始化 | 分段事务：① 占槽位+tag（`PROVISIONING`）→ ② 事务外探活+建树+写 `.env` → ③ 更新 `ACTIVE` | `plan_id` 唯一绑定活跃 Lane | 部分唯一索引 `uk_lane_active_slot` / `uk_lane_active_tag`，撞键退避重选 | 成功：`ACTIVE`；被拒：端口占用/Git 失败时执行回滚清理已建树并置 `FAILED_ROLLBACK`；结果不明（进程崩在 ②）：保留现场，重启对账标 `NEEDS_INTERVENTION` | 启动扫描超 5min 停在 `PROVISIONING` 的 Lane | R6、D-05、T3、T4 |
| 单元写树合回 Lane | Git 合并在事务外；成功后单事务更新单元状态与事件 | `(delegation_id, lane_head)` | 按规范化 Lane 仓路径持 `ReentrantLock` 串行 | 成功：清理二级树并推进下一单元；被拒：冲突/越界保留二级树并打回或转人工；结果不明：先读 Lane 仓 `git status` 与 HEAD 再决定，不自动 force reset | 人工详情抽屉核查 `delegation_merge_log` | R7、D-06、T14 |
| 分层测试与 L2 锁 | 无长 DB 事务；命令在事务外持信号量/锁执行，`finally` 必释放 | `plan_id + test_round + tier` | `BuildVerificationSemaphore` + `L2SharedEnvironmentLock` | 成功：进入下层或 `REPORTING`；被拒：退出码非 0 截断报错并触发修复（≤ 3 轮）；结果不明：超时杀进程树并转 `NEEDS_INTERVENTION` | 检查命令退出码与 `verification_json` | R8、D-07、D-08、T15–T17 |
| 最终验收合入/释放 Lane | 若选合入：按仓加锁预检并 `--no-ff` 合入（禁 push），全成功后置 `RELEASING` 并清理释放槽位 | `plan_id + action` | 按规范化主仓路径字典序加锁 | 成功：`COMPLETED` 且槽位释放；被拒：冲突回退 `ACTIVE` 保留现场；结果不明：保留 Lane 与主仓状态，报错交人工检查 | 活跃 Lane 列表展示滞留 `INTEGRATING`/`RELEASING` | R9、D-06、OQ-1 |

### 3.x 数据模型

## Lane 服务注册配置表

### contract-lane-service-profile

保存可复用的服务端口基址、默认分支、env 模板与分层验证命令，支撑原生 Lane 分配与导入 `services.json`（[R6][D-02]）。

| 列 | 类型 | 可空 | 默认 | 说明 | 状态 |
| --- | --- | --- | --- | --- | --- |
| `service_id` | `TEXT` | 否 | 无 | 主键，服务唯一标识（如 `vv-product-center-service`） | 拟新增 |
| `display_name` | `TEXT` | 否 | 无 | 服务展示名称 | 拟新增 |
| `kind` | `TEXT` | 否 | `'generic'` | 服务类型（`java`/`node`/`frontend`/`generic`） | 拟新增 |
| `repo_path` | `TEXT` | 否 | 无 | 主仓库绝对路径，须位于白名单根目录内 | 拟新增 |
| `base_branch` | `TEXT` | 否 | 无 | Lane 切分支的默认基准 ref | 拟新增 |
| `port_base` | `INTEGER` | 是 | `NULL` | 基准端口；偏移公式 `portBase + slot * 10`，可空表示无监听端口 | 拟新增 |
| `env_file` | `TEXT` | 是 | `NULL` | 前端/Node 仓内相对 env 文件路径（如 `.env.local`） | 拟新增 |
| `env_templates_json` | `TEXT` | 否 | `'{}'` | 写入 `env_file` 的键值模板 JSON | 拟新增 |
| `shell_env_templates_json` | `TEXT` | 否 | `'{}'` | 注入后端与测试子进程的环境变量模板 JSON | 拟新增 |
| `l0_checks_json` | `TEXT` | 否 | `'[]'` | L0 静态/单测命令数组 JSON | 拟新增 |
| `l1_checks_json` | `TEXT` | 否 | `'[]'` | L1 本机起服务/联调检查命令数组 JSON | 拟新增 |
| `l2_checks_json` | `TEXT` | 否 | `'[]'` | L2 共享环境检查命令数组 JSON | 拟新增 |
| `shared_env_key` | `TEXT` | 是 | `NULL` | L2 共享环境互斥锁键（如 `bj-vv-test`） | 拟新增 |
| `enabled` | `INTEGER` | 否 | `1` | 启用标记，`1` 启用 / `0` 停用 | 拟新增 |
| `created_at` | `INTEGER` | 否 | 无 | 创建时间戳（epoch 毫秒） | 拟新增 |
| `updated_at` | `INTEGER` | 否 | 无 | 更新时间戳（epoch 毫秒） | 拟新增 |

```sql
CREATE TABLE IF NOT EXISTS lane_service_profile (
    -- 服务唯一标识，与 services.json 的 id 对齐
    service_id               TEXT    PRIMARY KEY,
    -- 服务中文或可读展示名
    display_name             TEXT    NOT NULL,
    -- 服务类型：java / node / frontend / generic
    kind                     TEXT    NOT NULL DEFAULT 'generic',
    -- 主 Git 仓库绝对路径，须通过路径白名单校验
    repo_path                TEXT    NOT NULL,
    -- 创建 Lane worktree 的默认基准分支或引用
    base_branch              TEXT    NOT NULL,
    -- 监听基准端口，Lane 端口按 port_base + slot * 10 计算，NULL 表示无端口
    port_base                INTEGER,
    -- 需要合并写入的 env 文件相对路径，如 .env.local，可空
    env_file                 TEXT,
    -- 写入 env_file 的键值模板 JSON，支持 {tag}/{port}/{port:<serviceId>}
    env_templates_json       TEXT    NOT NULL DEFAULT '{}',
    -- 注入后端及验证子进程的环境变量模板 JSON
    shell_env_templates_json TEXT    NOT NULL DEFAULT '{}',
    -- L0 离线单测与静态检查命令数组 JSON
    l0_checks_json           TEXT    NOT NULL DEFAULT '[]',
    -- L1 隔离端口与染色联调检查命令数组 JSON
    l1_checks_json           TEXT    NOT NULL DEFAULT '[]',
    -- L2 共享测试环境检查命令数组 JSON，执行时需持有互斥锁
    l2_checks_json           TEXT    NOT NULL DEFAULT '[]',
    -- L2 共享环境互斥锁分组键，如 bj-vv-test，无 L2 时为 NULL
    shared_env_key           TEXT,
    -- 启用状态：1 启用，0 禁用
    enabled                  INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
    -- 创建时间 epoch 毫秒
    created_at               INTEGER NOT NULL,
    -- 最后更新时间 epoch 毫秒
    updated_at               INTEGER NOT NULL
);
```

#### 存量处理

全新表，无存量数据；部署后管理员可通过 `/api/admin/lane-services/import` 批量导入既有 `services.json`。

#### 回滚

确认无活跃 `lane_workspace` 依赖后，保留表或执行 `DROP TABLE IF EXISTS lane_service_profile;`。

## 任务级 Lane 工作区表

### contract-lane-workspace

记录每个任务的槽位、唯一 `vibe-tag` 与隔离生命周期状态（[R6][D-02][D-05]）。

| 列 | 类型 | 可空 | 默认 | 说明 | 状态 |
| --- | --- | --- | --- | --- | --- |
| `lane_id` | `TEXT` | 否 | 无 | 主键，Lane 唯一 ID | 拟新增 |
| `plan_id` | `TEXT` | 否 | 无 | 所属编排计划 ID | 拟新增 |
| `owner_user_id` | `TEXT` | 否 | 无 | 所属用户 ID（鉴权隔离） | 拟新增 |
| `lane_slug` | `TEXT` | 否 | 无 | 合法短标识（用于分支 `feature/<slug>` 与目录名） | 拟新增 |
| `slot` | `INTEGER` | 否 | 无 | 最小空闲正整数槽位（`>= 1`） | 拟新增 |
| `vibe_tag` | `TEXT` | 否 | 无 | 唯一染色标签（`vv-<lane_slug>`） | 拟新增 |
| `status` | `TEXT` | 否 | 无 | `PROVISIONING`/`ACTIVE`/`INTEGRATING`/`RELEASING`/`RELEASED`/`FAILED_ROLLBACK` | 拟新增 |
| `allocated_ports_json` | `TEXT` | 否 | `'{}'` | `{serviceId: port}` 已分配端口映射 JSON | 拟新增 |
| `error_message` | `TEXT` | 是 | `NULL` | 失败或回滚说明 | 拟新增 |
| `version` | `INTEGER` | 否 | `0` | 乐观锁版本 | 拟新增 |
| `created_at` | `INTEGER` | 否 | 无 | 创建时间戳（epoch 毫秒） | 拟新增 |
| `updated_at` | `INTEGER` | 否 | 无 | 更新时间戳（epoch 毫秒） | 拟新增 |
| `released_at` | `INTEGER` | 是 | `NULL` | 释放时间戳（epoch 毫秒） | 拟新增 |

```sql
CREATE TABLE IF NOT EXISTS lane_workspace (
    -- Lane 唯一主键 ID
    lane_id              TEXT    PRIMARY KEY,
    -- 关联的 agent_orchestration_plan.id
    plan_id              TEXT    NOT NULL,
    -- 属主用户 ID，用于越权隔离
    owner_user_id        TEXT    NOT NULL,
    -- Lane 规范化短名，用于拼装 feature/<lane_slug> 分支名和目录名
    lane_slug            TEXT    NOT NULL,
    -- 分配的槽位号，从 1 起取最小空闲正整数
    slot                 INTEGER NOT NULL CHECK (slot >= 1),
    -- 链路唯一染色标识，固定格式 vv-<lane_slug>
    vibe_tag             TEXT    NOT NULL,
    -- 生命周期状态：PROVISIONING / ACTIVE / INTEGRATING / RELEASING / RELEASED / FAILED_ROLLBACK
    status               TEXT    NOT NULL CHECK (status IN (
        'PROVISIONING', 'ACTIVE', 'INTEGRATING', 'RELEASING', 'RELEASED', 'FAILED_ROLLBACK'
    )),
    -- 已分配服务端口映射 JSON，如 {"vv-dine-order-service": 9202}
    allocated_ports_json TEXT    NOT NULL DEFAULT '{}',
    -- 最近一次分配或释放失败摘要，正常时为 NULL
    error_message        TEXT,
    -- 乐观锁版本号
    version              INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
    -- 创建时间 epoch 毫秒
    created_at           INTEGER NOT NULL,
    -- 更新时间 epoch 毫秒
    updated_at           INTEGER NOT NULL,
    -- 释放或回滚完成时间 epoch 毫秒，未结束为 NULL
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
```

#### 存量处理

全新表，无存量数据；不与旧聊天 `worktree` 耦合。

#### 回滚

仅在确认无未合并 worktree 后停用并保留或删除该表；回滚二进制时禁止删除磁盘 worktree 目录。

## Lane 仓级 Worktree 明细表

### contract-lane-repo-worktree

保存每个 Lane 下的多仓集成分支、工作树路径、基线 commit 与实际写入的 env 文件（[R6][D-02][D-06]）。

| 列 | 类型 | 可空 | 默认 | 说明 | 状态 |
| --- | --- | --- | --- | --- | --- |
| `id` | `TEXT` | 否 | 无 | 主键 | 拟新增 |
| `lane_id` | `TEXT` | 否 | 无 | 所属 `lane_workspace.lane_id` | 拟新增 |
| `service_id` | `TEXT` | 否 | 无 | 服务 ID 或未登记单仓相对名 | 拟新增 |
| `repo_path` | `TEXT` | 否 | 无 | 主仓库绝对路径 | 拟新增 |
| `base_ref` | `TEXT` | 否 | 无 | 基准分支 ref | 拟新增 |
| `base_commit` | `TEXT` | 否 | 无 | 切出时的基线 commit hash | 拟新增 |
| `branch_name` | `TEXT` | 否 | 无 | Lane 集成分支名（`feature/<lane_slug>`） | 拟新增 |
| `worktree_path` | `TEXT` | 否 | 无 | 磁盘独立 worktree 目录绝对路径 | 拟新增 |
| `allocated_port` | `INTEGER` | 是 | `NULL` | 该仓服务分配的偏移端口 | 拟新增 |
| `env_file_written` | `TEXT` | 是 | `NULL` | 实际合并写入的 env 文件路径 | 拟新增 |
| `env_keys_json` | `TEXT` | 否 | `'[]'` | 实际写入的 env key 列表（不含密钥值） | 拟新增 |
| `created_at` | `INTEGER` | 否 | 无 | 创建时间戳（epoch 毫秒） | 拟新增 |

```sql
CREATE TABLE IF NOT EXISTS lane_repo_worktree (
    -- 明细主键 ID
    id               TEXT    PRIMARY KEY,
    -- 所属 Lane ID，级联删除
    lane_id          TEXT    NOT NULL,
    -- 对应服务标识或单仓标识
    service_id       TEXT    NOT NULL,
    -- 主仓库规范化绝对路径
    repo_path        TEXT    NOT NULL,
    -- 创建 worktree 时的基准引用名
    base_ref         TEXT    NOT NULL,
    -- 创建 worktree 时的基线 commit OID
    base_commit      TEXT    NOT NULL,
    -- Lane 集成分支名，统一格式 feature/<lane_slug>
    branch_name      TEXT    NOT NULL,
    -- 隔离 worktree 绝对路径
    worktree_path    TEXT    NOT NULL,
    -- 分配给该服务的监听端口，无监听服务为 NULL
    allocated_port   INTEGER,
    -- 实际写入的 env 文件绝对路径，未写为 NULL
    env_file_written TEXT,
    -- 已写入 env 文件的键名列表 JSON
    env_keys_json    TEXT    NOT NULL DEFAULT '[]',
    -- 创建时间 epoch 毫秒
    created_at       INTEGER NOT NULL,
    UNIQUE (lane_id, service_id),
    FOREIGN KEY (lane_id) REFERENCES lane_workspace(lane_id) ON DELETE CASCADE
);
```

#### 存量处理

全新表，无存量数据。

#### 回滚

随 `lane_workspace` 一并保留供排查；若删除表结构，磁盘 `worktree_path` 与 `branch_name` 不得自动强删。

## 状态机事件流投影表

### contract-orchestration-plan-event

按 `(plan_id, seq)` append-only 持久化全阶段状态变更、澄清请求、审批通知与测试摘要，支持可恢复 SSE 回放（[R11][R12]）。

| 列 | 类型 | 可空 | 默认 | 说明 | 状态 |
| --- | --- | --- | --- | --- | --- |
| `plan_id` | `TEXT` | 否 | 无 | 所属计划 ID | 拟新增 |
| `seq` | `INTEGER` | 否 | 无 | 单计划内严格递增序号（从 1 起） | 拟新增 |
| `event_type` | `TEXT` | 否 | 无 | SSE 事件名 | 拟新增 |
| `payload_json` | `TEXT` | 否 | 无 | 事件载荷 JSON | 拟新增 |
| `created_at` | `INTEGER` | 否 | 无 | 记录时间戳（epoch 毫秒） | 拟新增 |

```sql
CREATE TABLE IF NOT EXISTS orchestration_plan_event (
    -- 所属编排计划 ID，级联删除
    plan_id      TEXT    NOT NULL,
    -- 计划内单调递增事件序号，供 Last-Event-ID 断线回放
    seq          INTEGER NOT NULL CHECK (seq > 0),
    -- 事件类型名称，如 workflow_state_changed
    event_type   TEXT    NOT NULL,
    -- 结构化事件载荷 JSON
    payload_json TEXT    NOT NULL,
    -- 写入时间 epoch 毫秒
    created_at   INTEGER NOT NULL,
    PRIMARY KEY (plan_id, seq),
    FOREIGN KEY (plan_id) REFERENCES agent_orchestration_plan(id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_plan_event_created
    ON orchestration_plan_event(created_at DESC);
```

#### 存量处理

全新表，存量 `LEGACY_MCP` 计划不补造历史事件，继续兼容既有 `chat_run_event`。

#### 回滚

停止写入后可执行 `DROP TABLE IF EXISTS orchestration_plan_event;`，不影响核心计划数据。

## 编排计划表主键与状态机扩展

### contract-tbl-orchestration-plan

将原 `parent_run_id` 主键重建为独立主键 `id`，新增状态机驱动字段，保留 `LEGACY_MCP` 兼容索引（[R1][D-01][D-03][D-07]）。

| 列 | 类型 | 可空 | 默认 | 说明 | 状态 |
| --- | --- | --- | --- | --- | --- |
| `id` | `TEXT` | 否 | 无 | 新主键；存量行回填 `parent_run_id` | 拟新增 |
| `parent_run_id` | `TEXT` | 是 | `NULL` | 兼容旧 MCP 或关联发起会话 Run | 拟修改 |
| `owner_user_id` | `TEXT` | 否 | 无 | 属主用户 ID（存量从关联 `chat_session` 补齐） | 拟新增 |
| `title` | `TEXT` | 否 | `''` | 任务简短标题 | 拟新增 |
| `requirement_text` | `TEXT` | 否 | `''` | 用户原始需求描述 | 拟新增 |
| `workspace_root` | `TEXT` | 是 | `NULL` | 目标工作区根目录 | 拟新增 |
| `target_services_json` | `TEXT` | 否 | `'[]'` | 目标服务 ID 或仓库路径数组 JSON | 拟新增 |
| `execution_engine` | `TEXT` | 否 | `'LEGACY_MCP'` | `STATE_MACHINE` 或 `LEGACY_MCP` | 拟新增 |
| `workflow_state` | `TEXT` | 是 | `NULL` | 后端状态机当前状态 | 拟新增 |
| `hitl_policy` | `TEXT` | 否 | `'TIERED'` | `TIERED` / `AUTO` / `CONSERVATIVE` | 拟新增 |
| `design_required` | `INTEGER` | 否 | `0` | 是否命中必写方案条件（0/1） | 拟新增 |
| `lane_id` | `TEXT` | 是 | `NULL` | 关联的活跃/历史 Lane ID | 拟新增 |
| `client_request_id` | `TEXT` | 是 | `NULL` | 创建幂等键 | 拟新增 |
| `retry_counts_json` | `TEXT` | 否 | `'{}'` | 各阶段逻辑打回与环境重试计数 JSON | 拟新增 |
| `artifacts_json` | `TEXT` | 否 | `'[]'` | `StageArtifact` 引用列表 JSON | 拟新增 |
| `clarification_json` | `TEXT` | 是 | `NULL` | 待回答问题与用户答复 JSON | 拟新增 |
| `conflict_warnings_json` | `TEXT` | 否 | `'[]'` | 与活跃 Lane 的文件足迹冲突预警 JSON | 拟新增 |
| `last_error_code` | `TEXT` | 是 | `NULL` | 最近挂起或失败原因码 | 拟新增 |
| `last_error_summary` | `TEXT` | 是 | `NULL` | 最近挂起或失败可读摘要 | 拟新增 |
| `last_event_seq` | `INTEGER` | 否 | `0` | 最新事件序号 | 拟新增 |

> 其余既有列（`revision`、`summary`、`approval_mode`、`approval_status`、`approval_comment`、`steps_json`、`step_checkpoints_json`、`version`、`created_at`、`updated_at`、`decided_at`）字段名、类型、约束与语义原样保留。

```sql
CREATE TABLE agent_orchestration_plan_v2 (
    -- 编排计划独立主键 ID，存量行以原 parent_run_id 回填
    id                     TEXT    PRIMARY KEY,
    -- 可空父 ChatRun ID，LEGACY_MCP 必填，STATE_MACHINE 可空
    parent_run_id          TEXT,
    -- 计划属主用户 ID，用于越权访问隔离
    owner_user_id          TEXT    NOT NULL,
    -- 任务标题，展示在收件箱列表
    title                  TEXT    NOT NULL DEFAULT '',
    -- 原始自然语言需求描述
    requirement_text       TEXT    NOT NULL DEFAULT '',
    -- 目标工作区根目录路径，可空
    workspace_root         TEXT,
    -- 目标服务 ID 或仓库列表 JSON
    target_services_json   TEXT    NOT NULL DEFAULT '[]',
    -- 驱动引擎：STATE_MACHINE 或 LEGACY_MCP
    execution_engine       TEXT    NOT NULL DEFAULT 'LEGACY_MCP' CHECK (execution_engine IN ('STATE_MACHINE', 'LEGACY_MCP')),
    -- 状态机当前阶段枚举值，LEGACY_MCP 为 NULL
    workflow_state         TEXT,
    -- 人工介入策略：TIERED / AUTO / CONSERVATIVE
    hitl_policy            TEXT    NOT NULL DEFAULT 'TIERED' CHECK (hitl_policy IN ('TIERED', 'AUTO', 'CONSERVATIVE')),
    -- 是否命中必写方案条件：1 必须出方案，0 满足小功能豁免
    design_required        INTEGER NOT NULL DEFAULT 0 CHECK (design_required IN (0, 1)),
    -- 关联的任务级 Lane ID，延迟分配前为 NULL
    lane_id                TEXT,
    -- 创建任务幂等键，与 owner_user_id 组成唯一约束
    client_request_id      TEXT,
    -- 分阶段逻辑打回与环境重试次数 JSON
    retry_counts_json      TEXT    NOT NULL DEFAULT '{}',
    -- 阶段工件元数据引用数组 JSON
    artifacts_json         TEXT    NOT NULL DEFAULT '[]',
    -- 澄清问题列表及用户答复 JSON，无澄清时为 NULL
    clarification_json     TEXT,
    -- 跨活跃 Lane 文件足迹冲突预警列表 JSON
    conflict_warnings_json TEXT    NOT NULL DEFAULT '[]',
    -- 最近一次挂起或失败错误码
    last_error_code        TEXT,
    -- 最近一次挂起或失败说明
    last_error_summary     TEXT,
    -- 最新已写入 orchestration_plan_event 的序号
    last_event_seq         INTEGER NOT NULL DEFAULT 0 CHECK (last_event_seq >= 0),
    -- 计划修订版本号，既有列
    revision               INTEGER NOT NULL CHECK (revision >= 1),
    -- 计划摘要，既有列
    summary                TEXT    NOT NULL DEFAULT '',
    -- 既有审批模式：AUTO_EXECUTE / CONFIRM_BEFORE_RUN
    approval_mode          TEXT    NOT NULL CHECK (approval_mode IN ('AUTO_EXECUTE', 'CONFIRM_BEFORE_RUN')),
    -- 既有审批状态
    approval_status        TEXT    NOT NULL CHECK (approval_status IN ('NOT_REQUIRED', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED')),
    -- 既有审批备注
    approval_comment       TEXT,
    -- 任务单元或计划步骤列表 JSON，既有列
    steps_json             TEXT    NOT NULL,
    -- 既有步骤级审批检查点 JSON
    step_checkpoints_json  TEXT,
    -- 乐观锁版本号，既有列
    version                INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
    -- 创建时间 epoch 毫秒，既有列
    created_at             INTEGER NOT NULL,
    -- 最后更新时间 epoch 毫秒，既有列
    updated_at             INTEGER NOT NULL,
    -- 审批决策时间 epoch 毫秒，既有列
    decided_at             INTEGER,
    FOREIGN KEY (parent_run_id) REFERENCES chat_run(id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_plan_parent_run
    ON agent_orchestration_plan(parent_run_id)
    WHERE parent_run_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_plan_owner_client_req
    ON agent_orchestration_plan(owner_user_id, client_request_id)
    WHERE client_request_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_plan_owner_state
    ON agent_orchestration_plan(owner_user_id, execution_engine, workflow_state, updated_at DESC);
```

#### 存量处理

启动迁移检测到 `agent_orchestration_plan` 缺少 `id` 列时，在停服迁移事务内按序执行：

- 备份原 SQLite 文件，新建 `agent_orchestration_plan_v2`；
- 复制全部存量行（`id = parent_run_id`、`execution_engine = 'LEGACY_MCP'`、`owner_user_id` 由 `chat_run → chat_session` 补齐，无则填 `'legacy'`）；
- `DROP` 旧表并 `RENAME` 新表，重建部分唯一索引与查询索引（依据 E8，无外键引用本表）。

#### 回滚

迁移前自动生成 SQLite 备份文件；若需回退旧二进制，停服后用迁移前备份或导出仅 `execution_engine = 'LEGACY_MCP'` 的行恢复原表结构。

## 委派记录表外键放开与阶段关联

### contract-tbl-agent-delegation

放开 `parent_run_id` 为可空，增加 `plan_id` 等状态机阶段关联列，完整保留 `agent_delegation_merge_log` 外键一致性（[R1][R7][D-01]）。

| 列 | 类型 | 可空 | 默认 | 说明 | 状态 |
| --- | --- | --- | --- | --- | --- |
| `parent_run_id` | `TEXT` | 是 | `NULL` | 兼容旧 MCP 委派；状态机委派可空 | 拟修改 |
| `plan_id` | `TEXT` | 是 | `NULL` | 关联 `agent_orchestration_plan.id` | 拟新增 |
| `stage_phase` | `TEXT` | 是 | `NULL` | 所属状态机阶段（如 `DESIGN_VERIFYING`） | 拟新增 |
| `unit_id` | `TEXT` | 是 | `NULL` | 所属原子任务单元 ID | 拟新增 |
| `attempt_no` | `INTEGER` | 否 | `1` | 同阶段或单元内的第几次执行 | 拟新增 |
| `lane_id` | `TEXT` | 是 | `NULL` | 执行时绑定的 Lane ID | 拟新增 |
| `verdict_json` | `TEXT` | 是 | `NULL` | 解析后的结构化判决 JSON | 拟新增 |

> 其余既有列（`id`、`agent_id`、`revision`、`sequence_no`、`client_request_id`、`resumed_from_id`、`plan_step_id`、`base_delegation_id`、`inspect_delegation_id`、`scope_policy_json`、`scope_violations_json`、`execution_audit_json`、`metadata_json`、`task_prompt`、`workspace_mode`、`status`、`snapshot_json`、`runtime_handle_json`、`resume_id`、`output_text`、`worktree_json`、`integration_status`、`cleanup_status`、`failure_code`、`public_error`、`version`、`created_at`、`started_at`、`finished_at`）原样保留。

```sql
-- 在 PRAGMA foreign_keys = OFF 的单事务内重建 agent_delegation_v2，关键增量约束如下：
CREATE TABLE agent_delegation_v2 (
    -- 委派记录主键 ID，既有列
    id                    TEXT    PRIMARY KEY,
    -- 可空父 ChatRun ID，LEGACY_MCP 必填
    parent_run_id         TEXT,
    -- 可空所属计划 ID，STATE_MACHINE 必填
    plan_id               TEXT,
    -- 状态机阶段名，如 CLARIFYING / DESIGN_VERIFYING / EXECUTING_UNITS
    stage_phase           TEXT,
    -- 原子任务单元 ID，非单元阶段为 NULL
    unit_id               TEXT,
    -- 同阶段或同单元执行尝试序号，从 1 起
    attempt_no            INTEGER NOT NULL DEFAULT 1 CHECK (attempt_no >= 1),
    -- 绑定执行时的 Lane ID，只读前置阶段为 NULL
    lane_id               TEXT,
    -- 后端校验后的结构化判决 JSON
    verdict_json          TEXT,
    -- 关联子 Agent 定义 ID，既有列
    agent_id              TEXT    NOT NULL,
    -- 子 Agent 已发布版本号，既有列
    revision              INTEGER NOT NULL CHECK (revision > 0),
    -- 父任务内单调递增序号，既有列
    sequence_no           INTEGER NOT NULL CHECK (sequence_no > 0),
    -- 调用方幂等请求 ID，既有列
    client_request_id     TEXT,
    -- 续跑来源委派 ID，既有列
    resumed_from_id       TEXT,
    -- 关联计划步骤 ID，既有列
    plan_step_id          TEXT,
    -- 串行代码接力上游委派 ID，既有列
    base_delegation_id    TEXT,
    -- 只读检视上游委派 ID，既有列
    inspect_delegation_id TEXT,
    -- 文件范围策略 JSON，既有列
    scope_policy_json     TEXT,
    -- 越界违规明细 JSON，既有列
    scope_violations_json TEXT,
    -- 命令执行审计摘要 JSON，既有列
    execution_audit_json  TEXT,
    -- 可扩展元数据 JSON，既有列
    metadata_json         TEXT,
    -- 委派任务提示词，既有列
    task_prompt           TEXT    NOT NULL,
    -- 工作区隔离模式：READ_ONLY / ISOLATED_WRITE，既有列
    workspace_mode        TEXT    NOT NULL CHECK (workspace_mode IN ('READ_ONLY', 'ISOLATED_WRITE')),
    -- 委派执行状态枚举，既有列
    status                TEXT    NOT NULL CHECK (status IN (
        'PENDING', 'RUNNING', 'SNAPSHOTTING', 'CANCEL_REQUESTED',
        'SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED'
    )),
    -- 冻结的角色配置快照 JSON，既有列
    snapshot_json         TEXT    NOT NULL,
    -- 运行时进程句柄 JSON，既有列
    runtime_handle_json   TEXT,
    -- CLI 会话恢复标识，既有列
    resume_id             TEXT,
    -- 委派输出正文，既有列
    output_text           TEXT    NOT NULL DEFAULT '',
    -- 隔离 worktree 状态 JSON，既有列
    worktree_json         TEXT,
    -- 合入状态枚举，既有列
    integration_status    TEXT    NOT NULL DEFAULT 'NONE' CHECK (integration_status IN (
        'NONE', 'UNMERGED', 'INTEGRATED', 'CONFLICT', 'DISCARDED'
    )),
    -- worktree 清理状态枚举，既有列
    cleanup_status        TEXT    NOT NULL DEFAULT 'NONE' CHECK (cleanup_status IN (
        'NONE', 'ACTIVE', 'CLEANED', 'CLEANUP_FAILED'
    )),
    -- 失败原因码，既有列
    failure_code          TEXT,
    -- 对外安全错误摘要，既有列
    public_error          TEXT,
    -- 乐观锁版本号，既有列
    version               INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
    -- 创建时间 epoch 毫秒，既有列
    created_at            INTEGER NOT NULL,
    -- 启动时间 epoch 毫秒，既有列
    started_at            INTEGER,
    -- 结束时间 epoch 毫秒，既有列
    finished_at           INTEGER,
    CHECK (parent_run_id IS NOT NULL OR plan_id IS NOT NULL),
    FOREIGN KEY (parent_run_id) REFERENCES chat_run(id) ON DELETE CASCADE,
    FOREIGN KEY (plan_id) REFERENCES agent_orchestration_plan(id) ON DELETE CASCADE,
    FOREIGN KEY (agent_id, revision) REFERENCES sub_agent_revision(agent_id, revision)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_del_parent_seq
    ON agent_delegation(parent_run_id, sequence_no)
    WHERE parent_run_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_del_plan_seq
    ON agent_delegation(plan_id, sequence_no)
    WHERE plan_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_del_plan_req
    ON agent_delegation(plan_id, client_request_id)
    WHERE plan_id IS NOT NULL AND client_request_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_del_parent_req
    ON agent_delegation(parent_run_id, client_request_id)
    WHERE parent_run_id IS NOT NULL AND client_request_id IS NOT NULL;
```

#### 存量处理

依据 E8，`agent_delegation_merge_log` 是唯一引用 `agent_delegation(id)` 的外键子表。迁移步骤：

- 关闭外键检查的单事务内复制存量行（回填 `plan_id = parent_run_id`、`attempt_no = 1`），`DROP` 旧表、`RENAME` 并重建索引；
- 重新开启 `PRAGMA foreign_keys = ON` 并执行 `PRAGMA foreign_key_check`，任一违规即中止启动并提示恢复备份。

#### 回滚

停服后用迁移前自动备份恢复原库文件，避免旧版本无法读取 `parent_run_id IS NULL` 的状态机委派行。

## 4. 接口、卡片与事件契约定义

详见 [接口契约.md](接口契约.md)（契约编号 05–17、20–21）。
