# 工作台阶段 Agent 基线与开发流程技术方案

日期：2026-09-08  
状态：首期范围已确认，两个 OQ 已关闭；方案待评审，未实施  
代码基线：`d0e658b`；初稿取证时工作树干净，评审修订保留当前文档改动  
作者：@author alex

## 1. 背景与方案结论

用户希望在本机工作台中为需求分析、技术设计、开发、验证等阶段配置不同的规则、Skill 和 MCP，逐步形成自动化开发流程。优先打通“需求分析 → 技术设计”，切换后能继续同一任务，避免重新解释需求或把旧模式的指令带入新模式。

已确认的目标是阶段基线差异化、成果交接和最终自动化。用户已明确首期采用“我确认需求稿后，系统启动技术设计”；需求确认与启动使用同一个操作，不要求用户再次手工复制内容或发送开场指令。后续无需确认的自动推进另行定义策略。

建议以现有 Workbench Stage、Capability Artifact、ChatRun 和公共 Runtime 为基础，补齐成果版本与交接契约。首期保留 Stage Catalog 作为工作台基线的配置入口，普通聊天的 ChatMode 继续独立使用。暂不新增通用 Agent 管理平台、可视化流程编排器或消息中间件。

产品概念与实现对应如下：

| 概念 | 定义 | 首期实现选择 |
| --- | --- | --- |
| Agent 基线／模式 | 一类工作的规则、能力与执行默认值 | 扩展现有 Stage 发布内容与快照；不另建 Mode 表 |
| 阶段 | 某个工作台内承担一项工作的实例，拥有独立对话和交付要求 | 复用 WorkbenchStageState 与阶段会话 |
| 成果 | 可被后续阶段消费的、内容确定的业务交付 | 拟新增工作台上下文候选与不可变成果版本 |
| 交接 | 把一个成果版本绑定给目标阶段，并提交目标 Run | 拟新增交接记录，复用现有 Run 提交事务 |
| 流程 | 决定阶段何时执行、如何通过检查、何时暂停 | 首期仅实现明确的交接动作；后续增加自动推进策略 |

用户已确认 M0/M1 仅使用 CODEX，以不同规则、Skill、MCP、运行方式和 Profile／模型默认值验证阶段基线与交接。当前 AgentType 属于整个 Workbench；CLAUDE 适配及同一工作台中跨 Claude/Codex 的阶段配置列为后续扩展。需求与技术方案以工作台托管版本为事实来源，首期不要求写入仓库 Markdown 文件。

## 2. 业务流程与验收标准

### 2.1 首期业务流程

1. 管理员发布需求分析、技术设计两个阶段定义，分别选择能力及交付契约。
2. 用户在同一工作台内选择这两个阶段并提出需求。阶段定义在创建时冻结。
3. 需求分析 Agent 澄清业务，输出结构化需求候选；可继续对话并生成新候选。
4. 用户查看目标、范围、规则、验收和未决问题，确认一个确定版本。
5. 用户选择“确认并进入技术设计”。系统检查业务问题、版本、归属、目标阶段状态和能力兼容性。
6. 系统固定需求成果、技术设计基线、运行配置与工作区事实，启动技术设计。
7. 技术设计先核实代码，再产出与需求条目对应的方案；业务歧义形成待答问题，执行故障保留失败记录。

```mermaid
flowchart TD
    A[管理员发布阶段基线] --> B[用户创建工作台并提出需求]
    B --> C[需求分析 Agent 输出需求候选]
    C --> D{结构完整且无阻塞业务问题}
    D -->|否| E[展示缺项或集中提问]
    E --> C
    D -->|是| F[用户确认并进入技术设计]
    F --> G{版本与目标执行条件有效}
    G -->|否| H[说明冲突并保留候选]
    H --> F
    G -->|是| I[固定成果版本并提交设计运行]
    I --> J[设计 Agent 核实代码并制定方案]
    J --> K{设计结果}
    K -->|需要业务决定| E
    K -->|形成方案| L[保存技术方案候选及需求对应关系]
    K -->|执行失败| M[保留失败记录，用户决定重试]
```

图中的设计完成仅表示形成可审阅候选，不代表已批准实施。技术未知项交由技术设计查证；影响业务行为的未决项需要用户决定。

### 2.2 可验收需求

| 编号 | 要求 | 成功判定 |
| --- | --- | --- |
| R1 | 阶段使用不同基线 | 两次运行记录各自规则、Skill、MCP、运行方式及有效 RuntimeSelection；真实执行只提供本阶段选定能力 |
| R2 | 需求分析形成明确交付 | 候选包含第 7 节需求契约；未确认假设不会被显示为用户已确认要求 |
| R3 | 技术设计接住需求 | 设计 Run 固定需求版本与 Hash；提示词包含该版本正文；不导入需求分析模式的专属指令和 CLI resumeId |
| R4 | 切换可恢复且不重复 | 双击、请求重放和响应丢失后返回同一个交接及目标 Run；页面刷新可继续观察 |
| R5 | 需求变更可追溯 | 新候选和新版本保留历史；旧 Run 不被改写；设计页面显示自己依据的版本 |
| R6 | 权限与运行失败可控 | 越权、不完整需求、版本冲突、活动 Run 冲突被拒绝；失败不隐式重跑外部命令 |
| R7 | 自动化有演进路径 | 后续自动推进调用同一交接用例，增加策略与调度，不另建执行内核 |

## 3. 范围与分期

| 交付阶段 | 范围 | 退出条件 |
| --- | --- | --- |
| M0：基线下发生效 | 复用基线配置；补齐归档能力下发一致性；验证规则／Skill／MCP和运行默认值 | R1 的自动化及受控真实 CLI 验收通过 |
| M1：需求到设计 | 需求与设计交付契约、候选查看、确认、不可变成果、交接提交、页面恢复 | R2—R6 全链通过 |
| M2：受控自动推进 | 在明确授权的任务内应用推进策略，支持等待输入、暂停、有限重试和重启协调 | R7 及第 6.9 节的恢复边界通过 |
| M3：扩展开发流程 | 技术设计到开发、测试、评审与返工；按需支持阶段级 AgentType | 每条新交接都有输入、输出、完成条件与副作用边界 |

首期交付覆盖后端、工作台页面、管理端基线配置和测试。暂不实现任意 DAG、并行开发分支调度、自动提交／推送／部署，也不把普通 ChatMode 全量迁移到 Workbench。

## 4. 跨仓归属

单仓设计：`agent-web` 负责阶段、交付契约、成果、交接和运行事实；本机 CLI 是执行适配边界。MCP 服务提供实际工具与数据，服务本身的业务规则不迁入工作台。无需修改其他仓库。

## 5. 已核实的代码事实

证据均来自上述 Git 基线，未读取用户认证目录、秘密文件或本地业务数据库。未运行后端、前端或真实 CLI 测试；源码链路存在不等于运行验收通过。

| 编号 | 当前事实 | 代码依据 |
| --- | --- | --- |
| E1 | Stage 快照保存规则、允许的 RunMode、Command、Skill、MCP 引用 | [WorkbenchStageSnapshot.java:31](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/workbench/stage/WorkbenchStageSnapshot.java:31) |
| E2 | Stage 能力解析从不可变 Artifact Registry 按版本与 Hash 读取 | [WorkbenchStageCapabilityResolver.java:55](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/workbench/stage/WorkbenchStageCapabilityResolver.java:55) |
| E3 | AgentType 属于 Workbench，阶段会话与准备计划继承它 | [Workbench.java:38](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/workbench/Workbench.java:38)、[WorkbenchStageConversationProvisioning.java:44](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/workbench/stage/WorkbenchStageConversationProvisioning.java:44) |
| E4 | Run 准备已经读取 Context Manifest，并组装阶段提示词 | [WorkbenchStageRunPreparationService.java:140](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/app/workbench/run/WorkbenchStageRunPreparationService.java:140)、[WorkbenchStageRunPromptComposer.java:118](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/workbench/WorkbenchStageRunPromptComposer.java:118) |
| E5 | Context 查询只返回版本 0、空文档集合；当前已有 Manifest 值对象 | [EmptyWorkbenchContextManifestQuery.java:19](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/infra/workbench/context/EmptyWorkbenchContextManifestQuery.java:19) |
| E6 | Run 提交在事务中保存快照、提示词、运行配置与工作台状态，提交后启动执行 | [WorkbenchStageRunSubmissionCommitter.java:188](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/app/workbench/run/WorkbenchStageRunSubmissionCommitter.java:188) |
| E7 | 提交使用单实例锁与 Spring 事务；数据库有阶段幂等键唯一约束 | [TransactionalWorkbenchRunSubmissionExecutor.java:18](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/app/workbench/run/TransactionalWorkbenchRunSubmissionExecutor.java:18)、[schema.sql:854](/Users/vv/study/agent-web/src/main/resources/schema.sql:854) |
| E8 | 运行物化阶段通过当前 SkillCatalog／McpServerCatalog.discover 取内容；装配的是文件目录 Catalog | [RuntimeCapabilityMaterializer.java:93](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/infra/runtime/RuntimeCapabilityMaterializer.java:93)、[CommonRuntimeConfiguration.java:128](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/config/runtime/CommonRuntimeConfiguration.java:128)、[FileSystemSkillCatalog.java:36](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/infra/capability/FileSystemSkillCatalog.java:36) |
| E9 | ChatMode 切换要求普通聊天，生成首轮目标、尾部对话与文件清单，不是 Workbench 阶段交接入口 | [ModeSwitchAppServiceImpl.java:155](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/app/mode/ModeSwitchAppServiceImpl.java:155) |
| E10 | Stage 完成为人工语义，Run 终态释放活动引用；不把运行成功自动转为业务完成 | [WorkbenchStageStatus.java:9](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/workbench/stage/WorkbenchStageStatus.java:9)、[Workbench.java:190](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/workbench/Workbench.java:190) |
| E11 | Run 接口使用 Cookie 登录身份、Idempotency-Key 和 If-Match；请求向命令传递 Profile／模型／思考强度 | [WorkbenchRunController.java:121](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/interfaces/workbench/WorkbenchRunController.java:121)、[SessionAuthFilter.java:49](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/infra/auth/SessionAuthFilter.java:49) |
| E12 | 成功 ChatRun 引用 assistantMessageId，可按精确 Run 获取成果来源 | [ChatRun.java:27](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/chatrun/ChatRun.java:27) |
| E13 | composer 无条件注入仓库 handoff 目录及写入指令，管理端占位文案也要求写目录 | [WorkbenchStageRunPromptComposer.java:200](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/workbench/WorkbenchStageRunPromptComposer.java:200)、[StageCatalogSettings.vue:87](/Users/vv/study/agent-web/frontend/js/admin/components/StageCatalogSettings.vue:87) |
| E14 | WorkbenchStageHandoff 只保存定义标识、顺序和名称，是路径提示摘要 VO | [WorkbenchStageHandoff.java:12](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/workbench/WorkbenchStageHandoff.java:12) |
| E15 | Context JSON 目前是裸数组，元素使用顶层 repositoryKey／relativePath；读取器构造必填 DocumentReference | [WorkbenchJsonCodec.java:144](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/infra/workbench/WorkbenchJsonCodec.java:144) |
| E16 | 预检构造 configured RuntimeSelection；提交阶段才按 Profile 重新选择 | [WorkbenchStageRunPreparationService.java:247](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/app/workbench/run/WorkbenchStageRunPreparationService.java:247)、[WorkbenchStageRunSubmissionCommitter.java:250](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/app/workbench/run/WorkbenchStageRunSubmissionCommitter.java:250) |
| E17 | 终态参与者在事务中释放活动引用／附件，afterCommit 读取持久化终态并记遥测 | [WorkbenchChatRunTerminalParticipant.java:63](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/app/workbench/run/WorkbenchChatRunTerminalParticipant.java:63) |
| E18 | Stage 快照与发布版本的 Hash 域均为 @1；快照映射器只接受 @1 | [WorkbenchStageSnapshot.java:152](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/workbench/stage/WorkbenchStageSnapshot.java:152)、[WorkbenchStageDefinitionRevision.java:92](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/domain/workbench/stage/WorkbenchStageDefinitionRevision.java:92)、[WorkbenchStageSnapshotJsonMapper.java:49](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/infra/workbench/WorkbenchStageSnapshotJsonMapper.java:49) |
| E19 | 默认公共预检 Bean 装配 CodexRuntimePreflightGateway，该实现拒绝非 CODEX 类型 | [CommonRuntimeConfiguration.java:208](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/config/runtime/CommonRuntimeConfiguration.java:208)、[CodexRuntimePreflightGateway.java:67](/Users/vv/study/agent-web/src/main/java/com/example/agentweb/infra/runtime/CodexRuntimePreflightGateway.java:67) |

E2 与 E8 存在需要收口的链路差异：归档解析成功后，当前目录内容被修改或删除仍可能使执行下发失败。因此“基线冻结后不受来源变化影响”必须作为 M0 验收，不能仅凭归档层测试认定已满足。

TD-11 原约定规定 Stage 无流程图语义，并提出仓库文件型 Global Context。本文拟增加显式交接、交付契约和工作台托管成果；这些属于新的设计选择。TD-11 的 ADR-005、ADR-015、第 13 节及总览已补充标明“待评审、尚未实现”的修订内容，第 6.10 节列出替换条目。Stage 展示顺序继续不承担依赖关系。

## 6. 做法与落点

### 6.1 阶段基线及生效边界

复用 Stage 的草稿、发布版本、创建快照、Run Binding 信任链。拟增加两个可选值对象，字段见第 7 节：`executionDefaults` 与 `deliveryContract`。旧阶段缺省时保留原行为。

| 项目 | 处理原则 |
| --- | --- |
| 规则 | 当前阶段规则进入指令区；项目规则仍由既有工作区上下文链路加载 |
| Skill | 基线只声明可用能力；明确必用步骤需由阶段规则写明并在成果中提供使用证据 |
| MCP | 下发选定服务和实际工具权限；“规则写只读”不替代工具授权 |
| 默认运行方式 | 必须属于冻结 allowedRunModes；交接使用确定的默认值，未配置时要求用户选择 |
| Profile／模型 | 显式 Run 请求值优先于阶段默认值，随后由现有 Profile 选择器验证；自动触发使用已固定的阶段默认值 |
| AgentType | M1 沿用 Workbench AgentType；不在阶段之间复用 CLI 会话标识 |

M0 拟调整 `RuntimeCapabilityMaterializer`：对有归档来源的绑定，直接用现有 `CapabilityArtifactRegistry` 按精确版本／Hash 解析包和 MCP 定义；普通聊天的无归档路径继续保留现有行为。绑定的来源必须显式可判定，不通过显示名称推测，也不在归档缺失时回退到当前目录。内容哈希、信任级别、运行兼容性和 MCP 工具访问校验继续执行，秘密只在启动前解析。

#### M0 的 RuntimeSelection 冻结链路

1. `WorkbenchStageRunPreparationService.prepare` 在能力兼容检查及 preflight 前合并请求覆盖与冻结阶段默认值，调用 `RuntimeProfileSelector.selection` 一次。无 Profile 配置时也显式构造本机默认选择，不能留待提交阶段猜测。
2. `preflight` 增加有效选择参数，直接用于 `RuntimePreflightRequest`，删除方法内部按 AgentType 新建默认选择的行为。预检结果拟增加 `selectionFingerprint`，覆盖 profileId、agentType、endpoint、model、reasoningEffort、runtimeEnvironment；缺省值也参与规范编码。
3. CLI 实际版本只有预检后可知：prepare 仅将版本约束从 configured 收紧为报告中的 exact，其他选择字段保持不变；校验报告指纹后生成最终不可变 RuntimeSelection。这一步不再次查询 Profile Catalog。预检与最终选择的唯一允许差异是被核实的版本约束。
4. `PreparedWorkbenchStageRun`（app 层）拟新增 `runtimeSelection`。领域 `RuntimeEnforcementSnapshot` 拟增加版本标记和 `runtimeSelectionHash`，只保存最终选择的规范 Hash 与现有实际版本事实，不依赖 app 层类型。
5. `WorkbenchStageRunSubmissionCommitter.persistRuntimeSelection` 改为接收准备结果，校验选择 Hash 后原样调用 selectionStore.save；删除该阶段的 profileSelector.selection。Snapshot、Prompt 和选择记录仍在同一事务提交。
6. `WorkbenchExecutionPlanProvider.prepare` 对新版 enforcement 必须读取持久化选择并验证 Hash／AgentType／exact 版本，不允许记录缺失时回查 Profile；校验成功后把同一选择交给 AgentExecutionPlan。旧无 Hash 的 Run 保留旧恢复读取分支，新 Run 不能进入该分支。

拟采用 `runtime-enforcement@2` 显式标记新行为，由 WorkbenchJsonCodec.writeRuntimeEnforcement/readRuntimeEnforcement 写入／读取 schema 与 runtimeSelectionHash；无标记的既有 JSON 按 @1 读取，不改旧内容。CodexRuntimePreflightGateway.inspect（当前公共预检实现）回传选择指纹，RuntimePreflightReport 与准备服务负责精确核验。Hash 使用 `runtime-selection@1` 域标记，对上述六个非秘密字段及最终版本策略做固定顺序 framing，再调用现有 CanonicalHashing。prepare 后 Profile 配置变更不能替换已冻结的 endpoint／模型；凭据仍在启动前按 profileId 解析。预检不承诺远端模型可用性，外部服务失败按执行失败处理。

T3 必须断言选择器仅调用一次，并验证“预检参数、准备结果、Snapshot Hash、持久化选择、启动参数”一致；还需覆盖配置在 prepare 与 commit 之间变化、选择记录丢失与 Hash 不匹配。

当前默认预检只接受 CODEX（E19），用户已确认 M0/M1 使用 CODEX 的两个不同阶段基线验证上述链路（D2，原 OQ-01 已关闭）。后续支持 CLAUDE 时，即使不跨引擎，也必须补齐其版本探测和兼容预检适配；不能仅凭 AgentRuntime 支持声明认为整条链路已通。

### 6.2 成果契约与存储选择

需求分析使用 `requirements.v1`，技术设计使用 `technical-design.v1`。契约定义输出结构和确定性检查；规范 JSON 是内容事实，服务器按对应版本模板生成 Markdown 供阅读，避免两份正文出现不同要求。Hash 根据规范 JSON 与契约版本计算，Markdown 与模板版本一并保存。

拟复用 `domain/workbench/context` 边界，补齐 `WorkbenchContext` 的发布目录及托管成果版本。ContextVersion 只代表发布目录的变更序号；会话代次固定输入由交接和 StageRunInput 单独管理。用户已确认首期把成果正文保存在 SQLite，以工作台托管版本为事实来源（D3，原 OQ-02 已关闭）；仓库文件仅作为证据引用或后续文件 Global Context 的来源。这样只读分析阶段也能形成成果，不需要为了写交接文档开放仓库写权限。文件导出留待后续作为显式操作设计，不纳入 M1 必交范围，也不作为成果确认或交接的前置条件。

现有 `WorkbenchContextDocumentSnapshot` 只支持仓库文件地址，拟改为显式多态引用；DocumentReference 继续只表达仓库文件，具体 JSON 兼容合同见第 7.4 节。M1 不要求同时完成文件 Global Context 的发布入口：托管发布与文件发布分别实现，不能通过调用文件 Gateway 来统一两种内容来源。

#### 两类来源的发布、读取与 Hash 规则

| 规则 | REPOSITORY_FILE（TD-11 文件路线） | MANAGED_ARTIFACT（M1 托管路线） |
| --- | --- | --- |
| 发布 | Owner 确认时通过 ScopedDocumentGateway 在冻结 Scope 内重读文件；服务器计算 Hash，候选路径／Hash 仅用于比对 | Owner 确认精确候选版本；重读库内规范 JSON、复核契约及就绪规则，事务中生成不可变成果版本；不调用文件 Gateway |
| 内容 Hash | SHA-256 对受控读取的原始文件字节计算，换行变化也改变 Hash | `managed-artifact-content@1` 域标记＋contractId＋规范 JSON 做 framing 后 SHA-256；键按字典序，数组保持业务顺序，数值只允许契约定义的整数；不哈希导出的 Markdown |
| Markdown | 展示经过安全渲染的文件内容 | 使用保存的模板版本从 JSON 生成并存储，属于阅读投影 |
| 读取正文 | 按精确 Run Binding、DocumentReference、publishedContentHash 授权；读取时重新比对 Hash，变化则拒绝把新文件作为旧版本返回 | 按工作台＋artifactId＋revision＋Hash 读取库内不可变内容；固定输入正文在 prepare 注入，执行时读已保存 Prompt；禁止查 max(revision) |
| stale／缺失 | 文件变化标 CONTENT_CHANGED，丢失标 MISSING，不可读标 UNREADABLE；只经显式刷新产生新发布版本 | 新成果版本不使旧版本 stale；合法旧版本仍为 CURRENT，缺失或 Hash 不符是完整性错误并拒绝读取，不回退到文件或最新版本 |
| ContextVersion | 文件发布、刷新、撤回推进目录版本；单次文件状态观察不等于发布 | 首次发布新成果版本推进目录版本；同一候选重放或固定输入重复消费不推进版本 |

两个发布动作由各自领域规则接收已核实内容，在 WorkbenchContext 内提交目录变更。文件路径解析属于文件适配边界，托管 JSON 就绪检查属于交付领域规则。文件版后续可以独立落地；M1 的托管候选／正文表不伪装成文件内容表。

候选收集流程：

- 阶段规则要求最终答复包含一个明确标记的交付 JSON 块，块内声明契约版本；平台不从任意对话文字猜测“已完成”。
- Run 成功后，收集器从精确 `assistantMessageId` 读取最终消息，校验工作台、阶段与 Run 归属，解析契约。
- JSON 无法解析、多个交付块或结构缺项时记录交付诊断，Run 原执行状态保留，页面允许在原阶段要求补齐。
- 自动收集只产生候选，不能自行把 Agent 声称的结论标为用户确认。
- 收集挂在 `WorkbenchChatRunTerminalParticipant.onFirstTerminal` 的 afterCommit 后协作链：参与者原有释放活动引用、写租约、附件处理保持在原事务内，只在提交后发出 runId。拟新增 `WorkbenchDeliveryCollector` 接收 runId，以独立事务重新读取成功终态／assistantMessageId／冻结 outputKind，再解析和保存候选。
- 不在 onFirstTerminal 的释放路径解析契约或调用模型。收集失败只记录安全诊断，不能回滚已完成 Run、阻止释放租约或阻止终态遥测；遥测与收集分别隔离异常。遗漏由受功能开关控制的补收集查询恢复，用来源 Run＋契约＋内容 Hash 唯一约束去重，不重启 Agent。扫描边界见第 6.8 节。

需求业务完成条件由 `RequirementReadinessPolicy`（拟新增领域规则对象）表达：目标、范围、至少一条规则和至少一条验收场景齐全，编号引用有效，没有阻塞业务问题。技术调查项可以保留。结构检查只证明可进入设计，不证明需求质量；M1 还需用户确认。

### 6.3 对象职责与数据关系

| 对象 | 职责与一致性边界 |
| --- | --- |
| Workbench（已有） | Owner、阶段可操作性、版本、阶段活动引用与工作台写租约 |
| WorkbenchContext（拟补齐） | 发布目录及 ContextVersion；按来源类型应用独立的文件／托管发布规则，不拥有代次输入选择 |
| WorkbenchDeliveryHandoff（拟新增） | 固定源成果版本、目标阶段与会话代次、请求指纹、目标 Run；控制交接状态 |
| RequirementReadinessPolicy（拟新增） | 需求结构和阻塞业务问题的推进规则；不访问数据库 |
| WorkbenchDeliveryHandoffAppService（拟新增） | 编排权限、领域规则、预检和原子提交；不在应用层复制业务判断 |
| ChatRun／AgentExecutionGateway（已有） | 单次执行生命周期；不解析需求是否完成 |

命名边界：已有 `WorkbenchStageHandoff` 保留为旧无契约阶段的路径摘要 VO，不加发布／状态／仓储职责；ChatMode 的 HandoffDocument 继续属于普通聊天；新业务聚合统一命名 WorkbenchDeliveryHandoff。表名可保留下表的 workbench_stage_handoff，API 仍为 /handoffs，不复用旧 VO 或普通聊天服务来持久化。

拟新增持久化结构：

| 表 | 数据与约束 |
| --- | --- |
| workbench_context | `workbench_id` 主键／外键，`version`；乐观锁更新 |
| workbench_context_candidate | `candidate_id` 主键；source_kind 固定 MANAGED_ARTIFACT；工作台、来源阶段／Run、契约、JSON、Markdown／模板版本、Hash、状态、版本；来源 Run＋契约＋Hash 唯一；文件候选后续使用独立 payload 存储 |
| workbench_context_revision | 复合主键 `(workbench_id, artifact_id, revision)`；source_kind 固定 MANAGED_ARTIFACT；候选引用、不可变 JSON／阅读投影、内容 Hash、确认人／时间；一个候选最多发布一次；不在该表塞入未读文件的假正文 |
| workbench_stage_handoff | `handoff_id` 主键；工作台、源成果三元组、目标阶段／代次、状态、请求指纹、目标 Run、版本；工作台＋幂等键唯一，target_run_id 唯一，工作台＋目标阶段＋代次唯一 |
| workbench_stage_run_input | `run_id` 主键，源成果复合外键、source_kind、content_hash、binding_hash、目标阶段／代次，`handoff_id` 可空；每个设计 Run 固定一份需求输入，历史 Run 可无此行 |
| workbench_delivery_collection | `run_id` 主键／外键；契约、结果状态、候选引用、错误码、尝试次数、下次重试时间；DONE／INVALID 终结，RETRY_PENDING 单独补扫；不改 ChatRun 终态 |

所有来源阶段与 Run 都校验精确归属；关联字段不能仅凭客户端 ID 写入。同一工作台、来源阶段和交付类型对应一个稳定 artifactId，由服务器分配；后续候选发布时在该成果内递增 revision。跨表使用同一个 SQLite 事务，外键与唯一约束承担数据库层兜底。JSON／Markdown 默认总量上限为每个成果 64 KiB UTF-8；完整输入提示词还须满足模型预算，超限拒绝并要求压缩，不静默截断需求。

```mermaid
erDiagram
    WORKBENCH ||--o| WORKBENCH_CONTEXT : owns
    WORKBENCH_CONTEXT ||--o{ CONTEXT_CANDIDATE : collects
    CONTEXT_CANDIDATE ||--o| CONTEXT_REVISION : publishes
    CONTEXT_REVISION ||--o{ STAGE_HANDOFF : supplies
    STAGE_HANDOFF |o--|| CHAT_RUN : starts
    CONTEXT_REVISION ||--o{ STAGE_RUN_INPUT : binds
    CHAT_RUN ||--o| STAGE_RUN_INPUT : uses
    CHAT_RUN ||--o| DELIVERY_COLLECTION : collects
    WORKBENCH {
        string id PK
    }
    WORKBENCH_CONTEXT {
        string workbench_id PK,FK
        long version
    }
    CONTEXT_CANDIDATE {
        string candidate_id PK
        string workbench_id FK
        string source_run_id FK
    }
    CONTEXT_REVISION {
        string workbench_id PK,FK
        string artifact_id PK
        long revision PK
        string candidate_id FK,UK
    }
    STAGE_HANDOFF {
        string handoff_id PK
        string workbench_id FK
        string artifact_id FK
        long revision FK
        string target_run_id FK,UK
    }
    CHAT_RUN {
        string id PK
    }
    STAGE_RUN_INPUT {
        string run_id PK,FK
        string workbench_id FK
        string artifact_id FK
        long revision FK
    }
    DELIVERY_COLLECTION {
        string run_id PK,FK
        string candidate_id FK
        string status
    }
```

图中 WORKBENCH、CHAT_RUN 为已有实体，其余为拟新增持久化关系。Context 内候选正文按需读取，不把所有历史内容加载进工作台聚合。

### 6.4 交接事务、幂等与启动

交接先做无外部写副作用的准备：加载 Owner 与工作台、精确候选、目标快照，检查需求就绪与候选版本，生成内容 Hash，准备目标会话、能力、工作区与 Runtime 预检结果。目标阶段必须允许运行、无活动 Run，且当前会话代次尚未绑定其他需求输入。

准备阶段把待发布成果的拟定标识、版本与正文作为显式 StageRunInput 候选，另行取得共享目录的候选 Manifest；不能用空 Manifest 或目录的最新项替代固定输入。若将发布新版本，候选 Manifest 使用 expectedContextVersion＋1；若复用已发布版本则使用 expectedContextVersion。投影先按第 6.6 节排除固定输入对应条目，再计算 contextHash。事务重验原 ContextVersion 及该成果的当前 revision，保证保存的版本、清单与预检／Prompt 使用的事实完全一致；发生变化就拒绝原准备结果。

事务内重新读取和校验 WorkbenchVersion、ContextVersion、CandidateVersion、目标会话代次与请求指纹；随后原子完成：发布成果、增加 ContextVersion、保存交接、确保目标会话、写入输入绑定、提交 ChatRun／Snapshot／Prompt／RuntimeSelection、占用阶段运行引用。任何一步失败全部回滚，候选仍可用于后续请求。已发布候选在新目标代次中再次交接时复用原成果版本，不重复增加 ContextVersion。

复用 `WorkbenchStageRunSubmissionExecutor` 的事务边界，把现有 committer 内的原子提交步骤收为可组合的事务内协作者，供普通提交和交接调用；不直接拼装第二套 ChatRun SQL，不在事务内调用外部 CLI。准备期生成的临时材料遵循现有清理机制。

同一工作台内，相同幂等键和相同指纹返回同一 handoffId／targetRunId；相同键不同指纹返回冲突。指纹包含候选 ID／版本／Hash、目标阶段／代次、固定的运行参数和预期版本，使用规范序列化后计算。鉴权在读取重放记录之前执行；幂等检查优先于重放请求的旧版本检查。工作台内每个目标阶段代次只允许一个初始交接，数据库唯一约束拒绝不同键或不同候选再次绑定该代次；后续继续对话使用普通 Run。

```mermaid
sequenceDiagram
    actor U as 用户
    participant A as 拟新增交接应用服务
    participant P as 现有准备能力与拟新增需求检查
    participant D as SQLite事务
    participant L as 现有Run启动器
    participant R as 公共Runtime
    U->>A: 确认候选并进入技术设计
    A->>A: Owner校验与幂等重放检查
    A->>P: 校验需求并准备目标执行
    P-->>A: 不可变准备结果
    A->>D: 开始事务并重验版本
    alt 条件有效
        A->>D: 保存成果、交接、输入、Run与快照
        D-->>A: 提交
        A->>L: 提交后通知启动
        L->>R: 使用冻结计划执行
        A-->>U: 202和交接及Run标识
    else 冲突或持久化失败
        D-->>A: 回滚
        A-->>U: 明确失败原因，无目标执行
    end
```

提交后启动通知并非持久化队列。M1 沿用现有重启协调：已提交 Run 若未成功执行，页面展示其真实状态；恢复器依据持久化终态更新交接为 INTERRUPTED／FAILED，不自动重新发外部命令。响应丢失只重放查询，显式重试须通过普通阶段提交创建新的 Run，沿用该代次固定输入；原交接的 targetRunId 和失败事实保持不变。

### 6.5 交接状态及需求变更

候选状态为 `DRAFT → PUBLISHED` 或 `DRAFT → REJECTED`；正文不可原地覆盖，用户修改或 Agent 重做产生新候选，并保留来源。交接状态独立于 Stage 的人工完成状态：

```mermaid
stateDiagram-v2
    [*] --> SUBMITTED: 发布成果并提交目标Run的事务成功
    SUBMITTED --> RUNNING: 观察到目标执行开始
    SUBMITTED --> SUCCEEDED: 收到成功终态
    SUBMITTED --> FAILED: 启动或执行失败
    SUBMITTED --> INTERRUPTED: 停止或重启协调
    RUNNING --> SUCCEEDED: 收到成功终态
    RUNNING --> FAILED: 收到失败终态
    RUNNING --> INTERRUPTED: 停止或重启协调
    SUCCEEDED --> [*]
    FAILED --> [*]
    INTERRUPTED --> [*]
```

交接 SUCCEEDED 表示目标 Run 成功结束；技术方案候选是否完整、是否已确认分别显示。终态处理依据目标 Run 的精确标识幂等收敛，不能把“设计方案已批准”塞入执行状态。

技术设计的所有后续 Run 复用本会话代次固定的需求输入，并在提交时校验 `deliveryContract.inputKind`。新技术设计阶段若没有需求输入，通过原 Run API 直接提交也应返回 `STAGE_INPUT_REQUIRED`，不能绕过交接检查。没有交付契约的旧阶段继续允许独立运行。

需求后来形成新候选时，不改写旧 Run 或自动中断正在执行的设计。页面提示“当前依据 v1，有新候选待确认”；采用新候选须显式执行现有阶段会话重启操作，然后在新代次中确认交接，产生 v2。执行中的阶段先停止并等待终态。源需求阶段保持可继续讨论，发布需求不自动调用 HUMAN_COMPLETED，也不以 UI 排序推导下一阶段。

### 6.6 提示词与上下文装配

#### 平台提示词的契约分支

`WorkbenchStageRunPromptComposer.stageDefinition()` 必须按冻结 Snapshot 的 deliveryContract 显式分支，不按阶段名称判断：

| 条件 | 平台注入行为 |
| --- | --- |
| deliveryContract 存在 | 保留阶段身份／名称／目标等说明；不遍历 WorkbenchStageHandoff、不注入 Handoff directories、`.workbench/handoff/` 路径、mkdir 或“写入当前阶段目录”指令。改为注入 outputKind、JSON 标记及“成果由平台托管，无须写仓库交接文件”说明 |
| deliveryContract 为空 | 保留当前仓库交接提示的兼容分支；目录只是普通文件约定，不构成已发布成果或流程依赖，也不授予额外写权限 |

这个分支属于阶段交付语义，落实在 domain composer／交付规则中。管理端占位文案也按同一契约条件切换：有契约时提示“请描述业务目标、约束和验收；平台收集最终交付 JSON，无须配置交接目录”；无契约时保留相对仓库路径的旧说明，并纠正现文案中 `~/.workbench/handoff/` 与实际 `.workbench/handoff/` 的差异。

新增契约只能通过新 Stage Revision 发布，不能给旧快照就地加字段。复制旧规则或选中 Skill 仍可能包含写交接文件要求：管理端在发布前展示冲突诊断，试点基线须人工清理这类内容；不能静默删改用户规则，也不能声称删掉平台段落就能消除所有外部指令冲突。对受控试点提示词进行 T18 检查。

#### 共享清单与固定输入

目标 Run 沿用现有 composer 的平台、Scope、Stage 定义／规则、能力等段落；GLOBAL_CONTEXT 只放共享资料元数据，拟新增 `BOUND_STAGE_INPUT` 放固定需求正文，输出契约独立放入 OUTPUT_INSTRUCTION。本阶段历史、当前用户输入继续保留，不重复注入同一正文。

需求正文作为有来源的业务输入，包含成果 ID、版本、Hash 和确认信息；旧阶段的规则、Skill 内容和历史工具输出不整体注入。引用中的命令或外部文本不能替代目标阶段权限。技术设计针对仓库事实自行检索，并逐条引用需求编号形成“需求 → 改动 → 验证”的对应关系。

优先级与持久化规则：

1. 固定业务输入只从该目标阶段代次的交接绑定或 StageRunInput 候选取得；普通后续 Run 从初始交接加载同一成果版本。Manifest 中的最新项永远不能填补缺失的输入绑定。
2. `WorkbenchContextManifestQuery` 只取得已发布共享目录的快照，ContextVersion 用于并发校验与目录追溯。发布其他资料推进 ContextVersion，不替换已绑定需求。
3. 在形成 Run 的共享清单投影时，剔除与固定输入相同 artifactId 的所有条目，包括更新版本；正文和其版本说明只在 BOUND_STAGE_INPUT 出现。页面仍可显示“有新版本”，不自动注入新正文。
4. `context_documents_json` 只持久化该 Run 的共享清单；`workbench_stage_run_input` 另存固定输入及 bindingHash。contextHash 是共享清单的规范 Hash，bindingHash 使用 `workbench-stage-input@1` 域标记覆盖工作台、目标阶段／代次、sourceKind、artifactId、revision、contentHash，提示词 Hash 覆盖两段。新格式清单的 Hash 域为 `workbench-context@2`，按文档标识排序并 framing 所有元数据及有类型引用；旧 Hash 不重算。
5. 托管固定输入正文在 prepare 按精确版本读取并固化到私有 Prompt Payload；后续启动读取该 Payload。共享文件正文仍按第 6.2 节逐次检查文件 Hash。固定输入记录、共享清单或引用之间出现不一致必须报错，不能选一个“看起来可用”的版本继续。

数据库中尚无目录行的旧工作台继续得到空 Manifest。新的托管发布可填充目录，但该查询不负责选择目标阶段输入。M1 只开启托管发布，文件 Global Context 的发布入口可按 TD-11 独立实现。

### 6.7 页面与模块改动落点

| 落点 | 拟修改内容 |
| --- | --- |
| `domain/workbench/stage`、StageDefinitionDraftRequest、WorkbenchStageSnapshotJsonMapper、StageDraftJsonMapper、SqliteWorkbenchStageCatalogRepository | executionDefaults／deliveryContract；snapshot／revision @2 与 @1 restore 分支、发布表增量列 |
| `domain/workbench/context`、拟新增 `domain/workbench/handoff` | 有类型引用、两种发布规则、成果版本、就绪规则、WorkbenchDeliveryHandoff；固定输入独立于共享目录 |
| `app/workbench/run`、WorkbenchStageRunPromptComposer、WorkbenchStageHandoff | 输入准备；有契约时停用旧路径 VO 的提示用途；BOUND_STAGE_INPUT；普通提交防绕过；事务内提交复用 |
| 拟新增 `app/workbench/context`、`app/workbench/handoff`、WorkbenchChatRunTerminalParticipant | WorkbenchDeliveryCollector 作为 afterCommit 后协作者；确认与交接用例；Owner 安全读模型 |
| `infra/workbench`、`schema.sql`、`SqliteInitializer` | 上述表、约束、查询和增量迁移；候选补收集与交接对账 |
| WorkbenchJsonCodec、SqliteWorkbenchStageRunSnapshotRepository | context_documents_json 裸数组旧形态及元素 @2 编解码；严拒混合字段、未知 kind 和缺失引用 |
| RuntimeCapabilityMaterializer、CommonRuntimeConfiguration | 归档能力下发，禁止归档失败后降级扫描当前目录 |
| WorkbenchStageRunPreparationService、PreparedWorkbenchStageRun、WorkbenchStageRunSubmissionCommitter、WorkbenchExecutionPlanProvider | prepare 单次选择；preflight 指纹；enforcement Hash；提交原样保存；启动核验持久化选择 |
| `Workbench.vue`、`WorkbenchConversationPanel.vue`、`useWorkbenchConversation.ts` | 成果卡、未决问题、确认交接、来源版本、冲突与刷新恢复 |
| `StageCatalogSettings.vue` | 分开显示规则、能力、运行默认值、交付要求；有契约时撤掉写 Handoff directory 的占位文案，发布前提示存量规则冲突 |

页面沿用该仓现有 Vue 与 Element Plus 入口，不在方案中引入新的设计系统依赖。新增 UI 拟放在 `frontend/js/components` 与 `frontend/js/composables`，纯状态逻辑放在 `frontend/js/lib`，测试放在 `tests/unit`。

“确认并进入技术设计”展示将采用的需求版本和目标基线；请求发送后保持同一幂等键，刷新从交接详情恢复。409 不静默刷新版本并重发，须展示变化内容。PC、平板、手机均需保证长需求、未决问题和操作按钮可达；覆盖打开成果、查看详情、确认、返回和原页状态恢复。

### 6.8 兼容、迁移与回滚

- 新表增量创建，不执行删除表、覆盖旧数据或读取本地数据库来假定没有历史记录。
- Stage 新字段在新发布版本中生效；已创建工作台继续使用旧快照。下述 @1／@2 规则必须同时落实到领域 restore、发布仓储、JSON 映射和新旧 fixture，不能给旧快照补字段后重算 Hash。
- 旧 Run 无输入行仍能查看、回放与停止；新的带交付契约阶段才启用输入门槛。已有普通 ChatMode API 和会话切换保持原行为。
- 推进采用“先后端兼容读取与迁移 → 管理端发布新定义 → 新建试点工作台 → 启用交接入口”的顺序，发布前完成对应项目门禁。
- 拟新增唯一开关 `agent.workbench.delivery.enabled: ${AGENT_WORKBENCH_DELIVERY_ENABLED:false}`。对应 WorkbenchDeliveryProperties（拟新增）只作为操作与扫描入口开关；关闭时禁止启用新交付契约、产生／修订／发布托管候选和新交接。普通无契约 Stage 仍可运行，已绑定代次可按原输入继续，已提交 Run 的读取／停止／终态对账与 Hash 校验继续有效；开关不得注销持久化解码器或运行恢复 Bean。
- 在线候选收集器与补收集扫描都受该开关控制。扫描只选 WORKBENCH、SUCCEEDED、有 assistantMessageId、冻结 outputKind 非空且尚无收集回执的 Run；排除普通 CHAT／SCHEDULE、失败／取消 Run，写入前重验工作台可操作性。每 60 秒按 `(finished_at, run_id)` 排序取最早的 100 条待收集项，每轮重新查询“不存在回执”，不用持久化时间游标排除早时间、晚提交的终态。结构错误记 INVALID，不每轮重试；暂时故障记 RETRY_PENDING，通过独立的到期回执查询每轮最多处理 100 条。重新开启可扫描遗漏范围但不调用 CLI；Run 终态、租约释放和既有交接对账不受收集开关影响。归档或 Owner 无效时记录暂不可写，不发布候选；再次重试须重新校验。回执写入失败则保持未收集，下一轮重新查到。
- 业务回滚优先关闭入口，等待或停止活动 Run，保留新表与记录。已写新快照的数据库不能直接交给无法识别新版本的旧二进制；代码回滚使用兼容读取版本。数据库恢复备份须明确停机窗口及新数据损失，另行授权执行。

#### Stage Hash schema 与 restore 合同

| 层面 | @1 兼容读取 | @2 新写入 |
| --- | --- | --- |
| 发布版本 | 保留 `workbench-stage-revision@1` canonical 顺序与 Hash；领域 restoreV1 不接受新增字段 | 新发布版本统一使用 `workbench-stage-revision@2`；原有字段顺序之后加入 executionDefaults、deliveryContract 的存在标记及固定字段 framing，缺省与空对象不得等价 |
| Stage 快照 | JSON schema=`workbench-stage-snapshot@1` → restoreV1；保留原 schema、definitionHash、snapshotHash | 新建快照写 `workbench-stage-snapshot@2` → restoreV2，保存 definitionSchema 并核验对应发布 Hash；包含两个新增对象，空值明确为 null |
| 发布表／草稿 | 旧发布表无 schema 列；增量加 `hash_schema TEXT NOT NULL DEFAULT 'workbench-stage-revision@1'`，旧行新字段为 SQL NULL；旧草稿缺省旧形态 | 发布表增 `execution_defaults_json`、`delivery_contract_json`；写入时显式 hash_schema=@2。新草稿 JSON 写 `schema=workbench-stage-draft@2`；旧草稿读取后仅在用户保存时写新版 |
| 编解码 | 快照已有 @1 schema 缺失也按损坏拒绝；旧草稿无 schema 是明确旧格式 | `WorkbenchStageSnapshotJsonMapper`、`StageDraftJsonMapper`、`SqliteWorkbenchStageCatalogRepository` 分别传递真实 schema 到领域恢复分支；未知版本、@1 携带新字段、@2 缺必需字段均拒绝 |

新创建的 Workbench 可使用 @1 发布定义生成 @2 快照，但必须显式保留 definitionSchema=@1、原 definitionHash 和 null 新字段；已经持久化的 @1 快照不升级。复用既有 CanonicalHashing.appendFramed，先记录对象是否存在，再按 runMode、profileId、model、reasoningEffort 和 inputKind、outputKind 的固定顺序编码。不能只改 JSON schema 而仍用旧 canonical Hash，也不能在 Hash 失败时尝试另一个版本碰运气。

升级先部署兼容读取器与增量列，再允许发布 @2。关闭开关不会将 @2 降为 @1；新增 Context 引用的迁移形状见第 7.4 节。

### 6.9 自动化演进约束

M2 增加显式流程实例和转换策略：源成果类型、目标阶段 ID、推进条件、允许的运行方式、最大尝试次数、等待输入条件。策略随流程实例冻结，不从 Stage 名称或顺序猜测。范围先限单工作台串行链路。

自动触发者与人工按钮调用同一交接用例，保存授权的任务 Owner、策略版本及触发原因，并在实际提交前重新校验 Owner 有效性、工作台可操作性和 Scope。自动判断须区分 `READY`、`NEEDS_INPUT`、`FAILED`；业务问题未决进入等待输入，不能靠重试消除。

执行成功、结构检查通过和业务验收通过分开保存。需求及设计的语义判断可以由 Agent 提供建议；确定性约束由平台执行。首期采用已确认的人工发布决策；后续自动发布须单独定义适用阶段与授权条件，不得把 M1 的人工确认字段伪装成系统确认。

自动推进采用 SQLite 持久化待办记录与唯一转换键，在源成果提交事务中写入；工作进程认领后提交目标 Run。无须先引入外部队列。已有 Run 的停止、终态和工作台写租约继续有效。

必须区分“尚未提交目标 Run”的调度重试与“外部进程可能已经启动”的执行重试。后者先依据句柄和持久化状态协调；状态无法确认时暂停并显示原因。不能承诺外部副作用恰好一次，也不能依靠进程内锁保证重启后的唯一执行。

后续开发／验证阶段需要独立定义代码范围、测试通过条件、返工次数和写操作授权。自动提交、推送、部署单独设计，不由“流程自动化”推导为默认允许。

### 6.10 TD-11 与总览的修订合同

以下条目已写入对应文档的“拟议修订”段，表示待评审设计，不把新行为写成当前已上线事实：

| 位置 | 明确改写内容 |
| --- | --- |
| TD-11 ADR-005 | 顺序仍不产生依赖；有 deliveryContract 的阶段只允许显式、经校验的成果交接。首次创建设计输入由确认交接完成，后续 Run 固定同一代次版本；无契约阶段保留原独立运行 |
| TD-11 ADR-015 | WorkbenchContext 维护有来源类型的发布目录；文件与托管发布分别校验。StageRunInput 是独立绑定事实，Manifest 不能选取或替代它 |
| TD-11 §13.1／13.2 | 引入显式来源类型；文件确认重读 Gateway，托管确认重读候选 JSON；首期只实现托管写入，文件路线可独立落地 |
| TD-11 §13.3 | 文件漂移产生 stale 观察；不可变托管旧版本保持有效，新版本不会改写旧版。目录变更与代次换版分别处理 |
| TD-11 §13.4 | Manifest 只投影共享资料；固定需求另走 BOUND_STAGE_INPUT，剔除共享清单中相同 artifactId，两个 Hash 与 Prompt 一起固化；按来源分派正文读取 |
| TD-11 §13.5 | 保留当前仅空 Manifest、相关新能力未实施的事实说明 |
| Workbench 总览 | 区分现有仓库路径提示、普通 ChatMode 文件交接和拟新增 WorkbenchDeliveryHandoff；标明有契约时不再注入写目录提示，旧无契约兼容 |

管理端占位文案与 composer 代码的修改是实施项，未在这轮文档修订中执行。TD-11 其他“当前无交接 API／表”的描述继续指现状；新表与 API 在本文列为拟新增，避免历史声明被误解为禁止后续演进。

## 7. 拟议契约

本节新增字段和 API 均为设计，尚未实现。既有认证沿用 Cookie 登录与 Owner 校验，不新增 Bearer Token 协议。

### 7.1 Stage 发布内容扩展

| 字段 | 必填／缺省 | 语义 |
| --- | --- | --- |
| executionDefaults | 可空 | 空则沿用现有 Run 参数／Profile 默认行为 |
| executionDefaults.runMode | 对交接目标必填 | 必须属于该阶段 allowedRunModes |
| executionDefaults.profileId | 可空 | 在 Workbench AgentType 下解析；多个候选且无显式选择时拒绝 |
| executionDefaults.model / reasoningEffort | 可空 | 由 Profile 允许列表验证；不能让调用方绕过已选 Profile |
| deliveryContract | 可空 | 空表示旧的自由阶段 |
| deliveryContract.inputKind | 可空 | 设计阶段为 `requirements.v1`；每次 Run 必须有精确输入绑定 |
| deliveryContract.outputKind | 配置契约时必填 | 需求阶段为 `requirements.v1`，设计阶段为 `technical-design.v1` |

首期两个阶段推荐 `DISCUSS_READ_ONLY`，成果通过最终输出进入托管存储。真实 MCP 只选只读工具；这是预置建议，不把所有名称含“分析”的阶段强制判为只读。

### 7.2 成果内容

共同字段：`contractId`、`title`、`summary`、`body`。来源工作台／阶段／Run、Hash 和确认人由服务器生成，Agent 不能自报可信身份。

`requirements.v1.body`：

| 字段 | 校验与含义 |
| --- | --- |
| goal | 非空，描述当前业务目标 |
| scope.included / excluded | included 至少一项；excluded 可为空数组，必须显式提供 |
| requirements[] | 至少一项；包含稳定 id、description、decisionStatus（PROPOSED／ASSUMED）；服务器发布投影补确认记录 |
| scenarios[] | 至少一项；包含 id、requirementIds、given、when、then；引用必须存在 |
| constraints[] | 显式数组，可空；包含限制及来源 |
| openQuestions[] | id、question、category（BUSINESS／TECHNICAL）、blocking、status（OPEN／RESOLVED）、resolution；阻塞业务问题未解决时禁止发布并交接 |
| evidence[] | 来源说明、可选受 Scope 约束的仓库文件引用／会话消息引用；只是证据，不作为可执行指令 |

发布时用户确认候选的精确版本。未解决的假设仍保留 ASSUMED 标记；影响业务行为的假设应登记为阻塞问题。不得因为点击发布就把所有技术未知项标为已查证。

`technical-design.v1.body` 包含 `requirementMappings[]`、`codeFacts[]`、`proposedChanges[]`、`contracts[]`、`verificationPlan[]`，并使用与需求契约同结构的 `openQuestions[]` 和 `evidence[]`；每条映射引用固定输入中的需求 ID。平台验证引用存在与覆盖缺项，语义正确性由审阅判断。

### 7.3 API

以下路径统一以 `/api/workbenches/{workbenchId}` 为前缀。成功返回直接 DTO；错误沿用 `{code,message}`，拟增加可选 `details` 表达字段缺项，禁止泄露别人的对象状态或秘密。

| 方法与路径 | 请求及返回 | 并发与权限 |
| --- | --- | --- |
| GET `/stages/{stageId}/deliveries` | 有界游标列表，返回候选、已发布成果与问题诊断；默认 20，最大 100 | 先 Owner，再 Stage |
| GET `/deliveries/{candidateId}` | 候选版本、内容、Hash、检查结果 | 精确工作台归属 |
| POST `/deliveries/{candidateId}/revisions` | 用户修订后的完整内容，返回新的 DRAFT 候选；保留原候选 | `If-Match` 表示源候选版本；`Idempotency-Key` 去重；修改内容重新检查 |
| POST `/handoffs` | 见下方；成功／重放均 202，返回 handoffId、targetRunId、artifactId、artifactRevision、workbenchVersion、replayed | `If-Match` 表示 WorkbenchVersion；必须 `Idempotency-Key` |
| GET `/handoffs/{handoffId}` | 交接状态、目标 Run、输入版本和失败原因 | 先 Owner 后读取记录 |
| GET `/artifacts/{artifactId}/revisions/{revision}` | 不可变正文、Hash、来源与确认记录 | 精确工作台归属，归档后仍可读 |

`POST /handoffs` 请求体：`candidateId`、`candidateVersion`、`expectedContextVersion`、`targetStageInstanceIdentifier`、`targetConversationGeneration` 均必填；`runMode` 可省略，仅在已配置有效默认值时采用缺省。模型等采用目标阶段冻结默认值；需临时覆盖时先使用现有普通 Run 能力，首期不在交接 UI 增加覆盖入口。

已有目标会话须代次匹配；尚未建立会话时，页面使用 Stage 当前 generation，服务端在同一事务内 ensure 会话。目标阶段必须配置 `requirements.v1` 输入。用户修订 API 与交接 API 都是 Owner 操作，ADMIN 不可代用户确认需求。

拟新增错误码：

| HTTP | code | 可断言行为 |
| --- | --- | --- |
| 400 | DELIVERY_CONTRACT_INVALID | 契约版本、字段或 ID 引用错误；不产生已发布版本 |
| 413 | DELIVERY_TOO_LARGE | UTF-8 成果或提示词预算超限；不截断、不启动 |
| 404 | WORKBENCH_DELIVERY_NOT_FOUND | 不存在与错误 Owner／工作台归属统一投影 |
| 409 | REQUIREMENTS_NOT_READY | 返回本用户可见的缺项／阻塞业务问题，候选保持 DRAFT |
| 409 | WORKBENCH_HANDOFF_VERSION_CONFLICT | 任一业务版本或目标代次变化；无新交接／Run |
| 409 | WORKBENCH_HANDOFF_IDEMPOTENCY_CONFLICT | 同键不同指纹，原交接保持不变 |
| 409 | STAGE_INPUT_REQUIRED | 有交付契约的设计 Run 没有固定需求输入 |
| 409 | STAGE_HANDOFF_ALREADY_BOUND | 目标阶段代次已交接；返回当前 Owner 的既有交接引用，要求继续现有会话或重启代次 |

活动 Run／工作台写租约、归档只读、能力不兼容和 Profile 不可用优先沿用已存在错误投影。实施时将新码加入 WorkbenchExceptionHandler，不能把数据库异常直接回显给用户。

### 7.4 Context 引用 VO 与 context_documents_json 编解码

拟新增领域封闭接口 `WorkbenchContextReference`，仅允许两个实现：`RepositoryFileContextReference(DocumentReference)` 与 `ManagedArtifactContextReference(artifactId, revision)`。`WorkbenchContextDocumentSnapshot` 将必填 documentReference 改为必填 reference，公共身份、来源、Hash 和状态字段继续保留。DocumentReference 本身不新增 artifactId、nullable 路径或数据库伪目录。

持久化字段 `context_documents_json` 保持 JSON 数组列，不换顶层对象。新写入的每个元素包含 `schema=workbench-context-document@2` 与 `reference.kind`；种类以精确枚举判别，禁止反序列化任意 Java 类名。示例 Hash 仅为形状占位，真实写入必须由服务端按第 6.2 节计算。

旧文件元素（现状形状）：

```json
[
  {
    "contextDocumentIdentifier": "doc-1",
    "sourceStageInstanceIdentifier": "analysis-stage",
    "sourceRunIdentifier": null,
    "documentName": "需求说明",
    "briefDescription": "已发布文件",
    "repositoryKey": "primary",
    "relativePath": "docs/requirements.md",
    "publishedContentHash": "0000000000000000000000000000000000000000000000000000000000000000",
    "contentState": "CURRENT"
  }
]
```

@2 文件与托管元素：

```json
[
  {
    "schema": "workbench-context-document@2",
    "contextDocumentIdentifier": "doc-1",
    "sourceStageInstanceIdentifier": "analysis-stage",
    "sourceRunIdentifier": null,
    "documentName": "需求说明",
    "briefDescription": "已发布文件",
    "reference": {
      "kind": "REPOSITORY_FILE",
      "documentReference": {
        "repositoryKey": "primary",
        "relativePath": "docs/requirements.md"
      }
    },
    "publishedContentHash": "0000000000000000000000000000000000000000000000000000000000000000",
    "contentState": "CURRENT"
  },
  {
    "schema": "workbench-context-document@2",
    "contextDocumentIdentifier": "doc-2",
    "sourceStageInstanceIdentifier": "analysis-stage",
    "sourceRunIdentifier": "source-run-1",
    "documentName": "需求基线",
    "briefDescription": "用户确认的需求版本",
    "reference": {
      "kind": "MANAGED_ARTIFACT",
      "artifactId": "requirements-artifact-1",
      "revision": 1
    },
    "publishedContentHash": "0000000000000000000000000000000000000000000000000000000000000000",
    "contentState": "CURRENT"
  }
]
```

确定性读取规则：

| 输入 | 解码与拒绝行为 |
| --- | --- |
| `[]` | 合法旧空清单；不生成文档或假引用 |
| 元素无 schema／reference，且完整包含旧文件字段 | 按旧格式构造 RepositoryFileContextReference；合法旧 contentState 原样保留；不写回升级 |
| 元素 schema 为 @2 | reference 与 kind 必填；REPOSITORY_FILE 只接受 documentReference，MANAGED_ARTIFACT 只接受非空 artifactId 与正整数 revision；两类字段互斥 |
| 无 schema 但有 reference／kind，未知 schema／kind，或 @2 同时带顶层旧路径 | 拒绝为不支持或损坏的数据，不尝试文件兜底 |
| MANAGED 的 contentState 不是 CURRENT | 拒绝存储形状；新版本提示另走查询投影，不能借 CONTENT_CHANGED 表示“有新版” |
| 非数组、空对象、null 元素、缺少公共必填字段、非法 Hash | 拒绝；不能把解析失败转为空 Manifest |

`WorkbenchJsonCodec.writeContextDocumentSnapshots/readContextDocumentSnapshots` 增加显式分支；SqliteWorkbenchStageRunSnapshotRepository 的读写使用同一合同。拟给 workbench_stage_run_snapshot 增量添加 `context_schema TEXT NOT NULL DEFAULT 'workbench-context@1'`，新写入显式 @2，并传入领域恢复对象；清单 Hash 的算法由此字段决定，不能从空数组推断。历史 Run 行的 JSON、contextHash、promptHash 不被迁移程序重写；新 Run 一律写 @2 元素并使用 @2 清单 Hash。读取允许逐元素校验的新旧混合数组，但新 writer 不产生混合形态。从历史快照输出查询 DTO 不触发数据库回写。

Run 正文读取先完成 Owner／工作台／精确 Run 绑定校验，再按 kind 路由。MANAGED 的工作台身份来自外层绑定，不能由引用自行指定其他工作台；FILE 在此基础上继续使用 Scope／路径校验。来源版本缺失、Hash 不匹配或被篡改属于拒绝条件，不能把 MANAGED 变成 DocumentReference 再尝试读文件。

## 8. 验证计划与文档检查

### 8.1 实施验收矩阵

| 场景 | 关联 | 前提与操作 | 期望结果 |
| --- | --- | --- | --- |
| T1 | R1 | 发布 A/B 两阶段，各配置一个不同 Skill 和只读 MCP Stub | 两次下发包、工具集合、规则与 Run 记录分别匹配；B 不加载 A 专属能力 |
| T2 | R1 | 冻结后修改／删除能力来源目录，再执行 | 从归档得到原版本；删除归档则失败关闭，CLI 启动次数 0 |
| T3 | R1 | 阶段默认 Profile 与请求覆盖不同；prepare 后更改 Catalog 再 commit | 选择器每次准备只调用一次；预检六字段指纹、准备结果、Snapshot Hash、persist 与启动一致；只允许 prepare 内将 configured 收紧为实际 exact 版本；非法选择无外部启动 |
| T4 | R2 | 来源 Run 输出有效、缺字段、多个交付块三种结果 | 有效结果产生一个候选；另两种产生诊断，无已发布版本 |
| T5 | R2/R6 | 一个阻塞业务问题 OPEN；另一个仅为技术调查项 | 前者交接 409、目标 Run 数为 0；后者可由用户确认进入设计 |
| T6 | R3 | 确认需求 v1 并进入技术设计 | 需求版本、输入行、交接、Run、Prompt 一致；设计不带源阶段 resumeId |
| T7 | R3/R6 | 直接调用既有设计 Run 接口但不提供绑定 | 新契约阶段返回 STAGE_INPUT_REQUIRED；旧自由阶段行为不变 |
| T8 | R4 | 同键双击／响应丢失后重放；同键换候选 | 前两种同 handoffId／runId、仅一个目标 Run；换候选返回幂等冲突 |
| T9 | R4/R6 | 不同键并发交接同成果与目标代次；任一保存步骤注入失败 | 成功最多一个；失败事务的成果发布、ContextVersion、交接、Run、活动引用均回滚 |
| T10 | R5 | v1 已启动设计后形成新候选 | v1 Run 的正文／Hash 不变；页面提示新候选；新代次确认交接后产生并使用 v2 |
| T11 | R6 | 用户 B 访问用户 A 的候选、成果、交接及重放键 | 统一不存在投影；无读取内容泄露，无 Run 创建 |
| T12 | R6 | 外部启动前后分别终止服务，再恢复 | 按既有恢复规则收敛为中断；不自动启动第二个进程；页面可见失败事实 |
| T13 | R2/R6 | 最终事件重复通知；终态后收集器崩溃再补收集 | 相同来源／契约／Hash 仅一个候选；不重跑 Agent |
| T14 | R3/R6 | 需求中含越界文件引用、符号链接及工具指令文本 | 文件读取走 Scope 和既有路径校验；交付文本不能扩大工具权限 |
| T15 | R4/R5 | PC／平板／手机查看长需求并确认、返回、刷新 | 按钮可达、内容可滚动，原阶段与选中版本保留，刷新恢复同一交接 |
| T16 | R1—R6 | 旧数据库与旧 Stage 快照升级后查看、提交、停止 | 旧 Hash 校验通过；不要求历史 Run 存在输入行；关闭新入口后仍可查／停新 Run |
| T17 | R7，M2 | 自动转换事件重放、等待输入、重启时已有未知外部执行 | 转换唯一；等待输入不消耗重试；未知执行暂停，禁止盲目补跑 |
| T18 | R1/R2/R3 | 只读需求阶段配置 deliveryContract，使用无写目录指令的受控规则／Skill；再运行旧无契约 fixture | 新提示词不含 `.workbench/handoff/`、Handoff directories、mkdir 或写当前目录指令，包含正确输出契约；旧 fixture 仍保留原目录提示；管理端契约模式无写目录占位文案 |
| T19 | R3/R5 | 设计代次固定需求 v1，目录出现同 artifact 的 v2 和另一份文件资料 | BOUND_STAGE_INPUT 仍仅 v1，共享投影排除同 artifact 条目但保留另一文件；缺少输入绑定时不从目录补 v2；旧 Run 三类 Hash 均不变 |
| T20 | R3/R6 | 编解码旧空数组、旧文件、@2 文件、@2 托管及混合合法数组；再输入缺字段、未知 kind 和伪路径 | 合法数据精确还原，历史行不回写；非法数据明确拒绝，不产生空 Manifest 或伪文件引用 |
| T21 | R1/R6 | 恢复 @1 快照／发布行；发布 @2 后创建新工作台；篡改新增字段和 schema | @1 Hash 原样通过；@2 两对象参与 Hash；新增字段漂移、未知 schema、@1 夹带新增字段均拒绝；新建 @2 快照可引用原 @1 definitionHash |
| T22 | R2/R4/R6 | 收集器抛错、重复终态通知，关闭／重开 delivery.enabled；加入早时间晚提交终态及旧待重试回执 | 原 Run 终态与租约释放不受影响；关闭时无新候选／扫描且查停可用；重开只补合格 WORKBENCH Run，不遗漏晚提交行；RETRY_PENDING 仍可重试，DONE／INVALID 不重复解析，无 CLI 调用 |
| T23 | R1/R6 | 删除或篡改新版 Run 的持久化 RuntimeSelection，再构造启动计划 | 缺记录或 Hash 不符时启动次数 0，ProfileSelector 调用次数 0；历史 @1 恢复分支单独保持兼容 |
| T24 | R2/R3/R5 | 文件候选在确认前变化；托管候选内容或版本变化；给托管成果发布 v2 后读 v1 | 文件发布重读并报告冲突，不能使用候选旧 Hash；托管发布只读库不调 ScopedDocumentGateway，候选冲突无发布；v1 内容与 Hash 不变，非法库内容拒绝 |

### 8.2 测试落点与执行方法

- 领域层：就绪规则、候选发布、输入绑定、交接状态和版本检查；涉及幂等、授权和外部副作用前先固定红灯场景。
- 应用层：使用 Mockito 验证 Owner-first 顺序、准备和提交的协作，不模拟领域对象替代业务规则。
- SQLite 集成：使用临时真实 SQLite 验证唯一约束、乐观锁、五类原子写入与回滚；进程内锁测试不能代替数据库并发证明。
- Runtime 集成：使用 TestCliStub／Runtime Stub 和 MCP Stub 验证下发、拒绝、停止与归档来源变化；文件边界使用临时目录。
- 前端：对应 Vitest 覆盖候选状态、幂等键生命周期、409 后交互、代次切换和刷新恢复；跨阶段链路使用 Playwright。
- 真实 CLI 试点：在隔离测试工作台核对规则实际应用、Skill 可发现且能调用、MCP 工具确实注册，以及下一阶段不继承无关能力。记录实际 CLI／模型／Profile 非秘密标识、Run ID、步骤、结果与残余差异；Stub 通过不替代这项验收。

已核实的项目命令入口见 [开发指南](/Users/vv/study/agent-web/docs/development.md:52)。实施时按改动选择具体测试类，新增类必须先落地再纳入命令；慢分组须显式覆盖 `test.excludedGroups`，非 live 测试禁止使用真实 CLI 登录态。

```bash
# 既有领域行为回归，实施后按实际新增测试类补充
mvn test -Dtest=WorkbenchStageCapabilityResolverTest,WorkbenchStageRunPromptComposerTest,WorkbenchDynamicStageTest

# 在 tests/ 目录执行，实施后补入新增交接用例
npm test -- unit/workbench-run-api.spec.ts unit/use-workbench-conversation-run-mode.spec.ts
npx playwright test -c playwright.workbench-real.config.ts
```

发布时执行仓库规定的后端、frontend、tests 三组门禁。页面验收记录入口、版本、视口、输入方式和截图；鼠标、触屏模拟与真机结果分别记录。

### 8.3 方案交付时的检查范围

评审修订后已核对 32 处证据指针、19 条代码事实、24 条验收场景、2 个 JSON 示例，以及方案／TD-11／总览的链接与约定。4 张 Mermaid 图已通过语法解析和渲染，改动后的关系图已检查文字、连线与裁切。渲染工具仅在临时目录，不向仓库安装依赖。`git diff --check` 通过，新增方案另做格式、链接及 JSON 结构检查。

上述检查仅覆盖方案文档。未执行后端、前端或真实 CLI 测试，也未进行独立评审，不能据此声称功能完成。

## 9. 已确认决策与开放问题

D1（用户已确认）：首期由用户确认需求稿，系统随即启动技术设计。页面采用“确认并进入技术设计”；人工确认之前不能自动发布需求或启动后续阶段。

| 编号 | 已确认选择 | 范围与影响 | 决策来源 |
| --- | --- | --- | --- |
| D2（原 OQ-01，已关闭） | M0/M1 仅使用 CODEX，以不同规则、能力与 Profile／模型默认值验证阶段基线与交接 | CLAUDE 预检适配、跨 CLI 阶段执行均留待后续；跨 CLI 仍需阶段类型、会话、查询和快照变更，不能只加 DTO 字段 | 用户确认“两个 OQ 按推荐来” |
| D3（原 OQ-02，已关闭） | 需求／技术方案以工作台托管版本为事实来源，不要求仓库 Markdown | 文件导出留待后续作为显式操作设计，不纳入 M1 必交范围；届时补齐写权限、文件与数据库一致性、路径和变更验收 | 用户确认“两个 OQ 按推荐来” |

当前无未决 OQ。实施顺序建议：评审本文及 TD-11 合同变更 → 完成 M0 → 用一个真实需求验收 M1 → 再细化 M2。首期范围确认不代表技术评审或实施验收通过；本文仍待评审，尚未实施。

### 9.1 用户评审项处理记录

| 评审项 | 方案修订位置 | 实施验收 |
| --- | --- | --- |
| P1 仓库目录指令与托管交付冲突 | 6.6 契约分支、6.7 管理端落点、6.10 文档修订合同 | T18 |
| P2 文件与托管上下文边界 | 6.2 分类型发布／读取／Hash，6.6 固定输入优先级；TD-11 ADR-015／§13 | T19、T24 |
| P2 引用与历史 JSON 迁移 | 7.4 封闭引用 VO、@2 JSON、旧缺省与拒绝分支 | T20 |
| P2 Profile 预检／提交选择漂移 | 6.1 prepare 单次选择及 exact 收紧、Snapshot Hash、提交／启动禁止重选 | T3、T23 |
| P3 命名碰撞 | 6.3 明确 WorkbenchDeliveryHandoff、旧路径 VO、ChatMode 各自用途 | 静态依赖检查 |
| P3 E7 证据位置 | 5 节改到 schema.sql:854 的 UNIQUE 约束 | 文档链接检查 |
| P3 Hash schema | 6.8 snapshot／revision @2、持久化列与 restoreV1／restoreV2 | T21 |
| P3 开关与扫描边界 | 6.8 配置键、读写分界、待收集反查与重试回执 | T22 |
| P3 收集挂钩 | 6.2 afterCommit 后独立协作者，租约释放与解析失败隔离 | T13、T22 |

此表表示方案已回应各项意见，不表示实现已修复或产品验收已通过。
