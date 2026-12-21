# 主 Agent 自动任务拆解可视化与串行接力 · AI 实施上下文

> 基线：`feat/workbench-agent-baselines-m0-m1` @ `b68c535`（工作区含未提交的 7 项走查修复，禁止回退）。

## 1. 关键代码证据（E1–E8）

| 编号 | 文件 | 核实事实 |
| --- | --- | --- |
| E1 | `src/main/java/com/example/agentweb/app/chat/ChatAppServiceImpl.java` | 第 144、166–170 行 `requireDefaultMode` 阻止新建会话传入 `modeId`；但 `ChatSession.bindMode` 与 `StartSessionRequest.modeId` 已完整存在。 |
| E2 | `frontend/js/App.vue` | 第 52 行将 `<mode-switcher>` 限制在 `activeSessionId && ...`，第 470 行 `<chat-panel>` 未传递 `:mode-id="effectiveModeId"`，尽管 `chat-panel.vue` 第 388 行已透传 `props.modeId`。 |
| E3 | `src/main/java/com/example/agentweb/app/runtime/ChatExecutionPlanProvider.java` | 第 259–272 行 `appendOrchestrationAnnouncement` 仅列出 7 个工具和并发上限，未给出拆解/串并行协议，也未注入 `ModeSnapshot.defaultPrompt`。 |
| E4 | `src/main/java/com/example/agentweb/domain/mode/OrchestrationPolicy.java` | 现有 7 个字段，`appendCanonical` 按固定行序写入哈希，新增 `planExecutionMode` 需仅在非默认值时追加以兼容存量快照哈希。 |
| E5 | `src/main/java/com/example/agentweb/infra/orchestration/GitDelegationWorktreeAdapter.java` | `inspectBaselines` 固定读取主仓库 `HEAD` 作为 `baseCommit`；按 `AllocateWorktreeRequest` 传入 `baseCommitOverrides` 即可直接从上游 `headCommit` 切分支。 |
| E6 | `src/main/java/com/example/agentweb/infra/orchestration/DelegationWorktreeIntegrator.java` | 第 203–213 行 `isAlreadyIntegrated` 若 `delHead.equals(baseCommit)` 直接返回 `true`；当下游从尚未合入的上游 commit 切出且零改动时会被误判为已合入，必须补 `merge-base --is-ancestor` 核验。 |
| E7 | `src/main/java/com/example/agentweb/app/orchestration/DelegationExecutionPlanFactory.java` | `READ_ONLY` 模式目前固定使用 `parentLayout.getPrimaryRepositoryRoot()`；传入 `inspectWorktree` 时切到上游工作区目录并保留只读沙箱。 |
| E8 | `src/main/java/com/example/agentweb/infra/orchestration/SqliteDelegationQueryService.java` | 按 `agent_delegation JOIN chat_run` 分组查询；需叠加查询 `agent_orchestration_plan` 才能恢复“已出计划但未派发委派”的会话视图。 |

## 2. 规则归属与分层设计

- **domain**：
  - `mode/OrchestrationPolicy.java`（新增 `PlanExecutionMode`）
  - `orchestration/PlanApprovalStatus.java`、`OrchestrationPlanStep.java`、`OrchestrationPlan.java`、`OrchestrationPlanRepository.java`
  - `orchestration/AgentDelegation.java`（新增 3 个不可变血缘字段，控制 ≤ 495 行）
- **app**：
  - `chat/ChatAppServiceImpl.java`（放开 `modeId` 绑定并校验运行时）
  - `mode/ModeSwitchAppServiceImpl.java`（切换至编排模式校验 `CODEX`）
  - `runtime/OrchestrationPromptProtocolBuilder.java`（生成自动拆解与串并行协议）
  - `orchestration/OrchestrationPlanViewModels.java`、`OrchestrationPlanCoordinator.java`、`OrchestrationPlanAppService.java`
  - `orchestration/OrchestrationSerialHandoffResolver.java`（校验互斥、上游状态与摘要构建）
  - `orchestration/OrchestrationSpawnService.java`（接入审批门控、`planStepId` 校验与串行接力解析）
- **infra**：
  - `database/SqliteInitializer.java`、`src/main/resources/schema.sql`（幂等建表与加列；注释禁止分号）
  - `orchestration/SqliteOrchestrationPlanRepository.java`、`SqliteAgentDelegationRepository.java`、`SqliteDelegationQueryService.java`
  - `orchestration/GitDelegationWorktreeAdapter.java`、`DelegationWorktreeIntegrator.java`
- **interfaces**：
  - `orchestration/OrchestrationMcpToolSchemas.java`、`InternalOrchestrationMcpController.java`、`DelegationController.java`
  - `dto/ModeDtos.java`

## 3. 并发、竞态与 SQLite 约束

- **防丢唤醒**：`wait_plan_approval` 先读库 → 未决策时注册 waiter → 再二次读库；审批/驳回在事务提交后唤醒 `planCoordinator.completeWaiters(updated)`（使用 `TransactionSynchronizationManager` 或提交后显式调用）。
- **父 Run 取消联动**：`OrchestrationAppService.onParentStopRequested` 与 `onParentTerminal` 调用 `planCoordinator.cancelWaitersForParent(parentRunId)`，立即释放等待线程。
- **SQLite 锁边界**：Git 命令（`rev-parse --verify`、`worktree add`、`merge-base`）与 `wait_plan_approval` 均在数据库事务外执行；`schema.sql` 保持无注释分号。
- **单文件行数上限**：所有新建与改动 Java 文件控制在 ≤ 500 行、单方法 ≤ 50 行、圈复杂度 ≤ 10、参数 ≤ 5，无通配符导入。
