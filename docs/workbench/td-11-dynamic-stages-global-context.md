# TD-11 Workbench Dynamic Stage 与全局上下文

> 状态：已接受，实施中
> 日期：2026-08-05
> 基线：[Workbench 技术设计总览](README.md)
> @author alex

> 2026-09-08 评审修订：ADR-005、ADR-015 和第 13 节补充契约成果交接的拟议行为，尚未实现。详细契约与迁移见[阶段 Agent 基线与开发流程方案](../designs/workbench-agent-baselines-and-development-flow.md)。未标为拟议的在线能力描述仍以当前代码为准。

## 1. 结论

Workbench 采用 Dynamic Stage 单模型。系统没有需要保留或转换的 Workbench 数据，因此直接以 Stage Catalog、不可变 Stage Snapshot 和 Stage Run 作为唯一在线模型，不写入 Phase 记录，不提供旧接口适配、旧前端状态恢复或应用内模型迁移。

管理员发布 Stage Definition；用户创建 Workbench 时选择 Definition Identifier；服务端按 Published Revision 的 `sequenceNumber` 排序并冻结 Stage Snapshot。已有 Workbench 永远按自身 Snapshot 工作，不回查当前 Catalog 来改变行为。

当前 Stage 之间没有前置、后置、Gate、默认上游或自动流转。顺序只负责管理端排序、创建页展示、Workbench 导航和未来全局上下文分组。拟议的契约成果交接只使用显式源成果版本与目标阶段绑定，规则见 ADR-005；不得把显示顺序变成依赖图。

每次 Stage Run 再次冻结实际使用的能力、上下文、工作区和 Prompt 事实。Command、Skill、MCP 必须从 Stage Snapshot 指向的不可变 Artifact 解析，不能从当前 Workspace 重新发现。

完整 Workbench Global Context 尚未进入在线主链。当前 Run 使用确定性空 Manifest：

```text
contextVersion = 0
documents      = []
promptContent  = Context version: 0
                 No published documents.
```

该基线表示当前没有已发布 Context Document，不是其他模型的回退路径。

## 2. 目标关系

```text
Capability Source Configuration
    ├── Command Catalog
    ├── Skill Catalog
    └── MCP Server Catalog
                  │ 发布时校验、归档内容与 Hash
                  ▼
         Workbench Stage Catalog
         ├── Definition
         ├── Draft
         ├── Published Revision
         ├── Disabled
         └── Catalog Version
                  │ 创建时按 Published Sequence 排序并冻结
                  ▼
          Workbench Stage Snapshot
                  │ Run 提交时解析不可变 Artifact
                  ▼
           Workbench Run Binding
           ├── Stage Snapshot Hash
           ├── Command Binding
           ├── Capability Binding
           ├── Runtime Compatibility
           ├── Context Manifest
           ├── Repository Scope
           ├── Workspace Snapshot
           └── Prompt Payload

Stage Run ──提出文档候选──> Owner 确认 ──> Workbench Global Context
                                                   │
                                                   └── 后续 Stage Run 可见
```

## 3. 适用范围与取代关系

本设计是当前 Workbench 实现合同，在冲突范围内取代固定工作单元、阶段交接、专属评审和阶段能力覆盖设计。其他通用 Chat 或 Runtime 中出现的 review、handoff 概念不在本设计范围内。

继续保留的公共能力包括：

- Repository Scope 与 Workspace Snapshot；
- ChatRun、SSE、Run History、Stop 与恢复协调；
- 不可变 Capability Binding；
- Document Browser 的安全路径边界；
- Admin Workbench 查询、停止、对账和审计；
- 公共 Runtime 命令分类（TEST/BUILD 进度事件）。

Workbench 当前不提供：

- 固定工作单元 Run、Conversation 或 Attachment；
- Workbench Handoff；
- Workbench Review Opinion 或 Modify Confirmation；
- Workbench Capability Override 或 Profile；
- Admin Phase Capability；
- 类型化高影响操作 Proposal、Approval 或 Execution API。

## 4. 产品决策

| 主题 | 决策 |
| --- | --- |
| Stage 生命周期 | Draft、Published Revision、Disabled |
| Stage 更新影响 | 只影响之后创建的 Workbench |
| 创建选择 | 用户提交 Definition Identifier 集合，不提交排序 |
| Stage 顺序 | 服务端使用 Published Revision 的 `sequenceNumber` |
| Workbench Stage | 创建时冻结，之后不可变 |
| Stage 关系 | 无依赖、Gate、默认上游或自动推进 |
| Conversation | 每个 Stage 独立，并以 Generation 管理重启 |
| 活动 Run | 每个 Stage 最多一个；Workbench 最多一个活动写 Run |
| Run Mode | 来自 Stage Snapshot 的 `allowedRunModes` |
| Capability | 发布时归档精确内容；Run 时按 Artifact 解析 |
| Global Context | Workbench 级发布文档清单，变化只影响下一次 Run |
| 当前 Context | 版本 0 的确定性空 Manifest |
| 高影响操作 | 无业务审批 API；commit/push/部署/生产写入由 Stage Rules 与 Skill 约束，不由 Runtime 拦截 |

## 5. 架构决策

### ADR-WB-DYN-001：Stage Catalog 是定义与顺序的权威来源

`WorkbenchStageCatalog` 管理 Definition、Draft、当前 Published Revision、Disabled 状态和 Catalog Version。Stage 全局顺序属于 Published Revision，不属于 Workbench 创建请求。

### ADR-WB-DYN-002：Published Revision 不可变

编辑已发布 Stage 时创建或更新 Draft。只有发布成功才产生下一号 `WorkbenchStageDefinitionRevision`；旧 Revision 与已归档 Artifact 不允许原地修改。

### ADR-WB-DYN-003：服务端冻结顺序

Workbench 创建请求只提交 Definition Identifier 集合和读取时的 Catalog Version。服务端重新加载 Catalog、校验版本、拒绝不存在或 Disabled 的 Definition，并按 Published Sequence 生成非空 Stage Snapshot 集合。客户端数组顺序不是业务事实。

### ADR-WB-DYN-004：Workbench Stage Snapshot 不跟随 Catalog 变化

创建后的 Workbench 不回查当前 Definition 来改变名称、说明、顺序、Rule、Command、Skill、MCP 或 Run Mode。发布、停用和重排只影响之后创建的 Workbench。

### ADR-WB-DYN-005：Stage 没有流程图语义

Stage 的 `sequenceNumber` 只用于展示和分组。聚合与应用服务不得从相邻位置推导前置条件、默认输入、完成 Gate 或下一 Stage。

拟议修订（待评审、尚未实现）：

- deliveryContract 为空的旧阶段继续独立运行；其仓库 handoff 路径提示只是一种文件写作约定，不能充当成果发布或前置条件。
- 有 deliveryContract 的阶段通过 WorkbenchDeliveryHandoff 显式绑定源成果版本与目标阶段／会话代次。首期由用户确认需求稿后提交技术设计 Run；后续同代次 Run 必须复用固定需求输入，原 Run API 也不能绕过输入检查。
- 平台为有契约阶段注入托管成果与输出 JSON 说明，停止注入 `.workbench/handoff/` 目录、mkdir 和写当前阶段目录的指令；旧无契约阶段保留现有提示。
- WorkbenchStageHandoff 继续只作旧路径摘要 VO。新聚合使用 WorkbenchDeliveryHandoff，普通 ChatMode 文件交接保持独立。自动转换策略另期引入，不从阶段名称或位置推断。

### ADR-WB-DYN-006：能力边界分层

以下边界不得合并：

1. Capability Source：系统从哪里发现能力；
2. 当前 Catalog：当前能发布哪些能力；
3. Published Revision：某次 Stage 发布选择了什么；
4. Workbench Stage Snapshot：某个 Workbench 创建时冻结了什么；
5. Run Binding：某次运行实际采用了什么。

### ADR-WB-DYN-007：发布时归档精确 Capability Artifact

Stage 发布必须归档 Command、Skill、MCP 的精确内容、业务版本、内容 Hash 和序列化 Payload Hash。Run 只通过 Artifact Registry 解析 Snapshot 引用。来源目录之后被修改或删除不影响已冻结 Workbench；Artifact 缺失、Hash 不匹配或无法解析时失败关闭。

### ADR-WB-DYN-008：唯一 Stage Run 身份

Stage Run 的身份固定为：

```text
originReference    = workbenchId + ":" + stageInstanceIdentifier
runOrigin          = WORKBENCH
sessionKind        = WORKBENCH_STAGE
executionContextId = runId
```

不得从 Stage 名称、数组位置或当前 Catalog 推断 Run 归属。

### ADR-WB-DYN-009：Owner-first 授权

所有 Owner Run 读取、SSE、Stop 和 Capability 查询都必须先确认 Workbench Owner，再解析或访问 Run：

```text
加载 Workbench
→ 校验 Owner
→ 解析 Run ID
→ 查询 Stage Run Snapshot
→ 查询 ChatRun
→ 校验 Workbench、Stage 与 Origin 精确一致
```

Owner、Workbench、Stage、Run、Run ID 或 Origin 任一不匹配，对外统一投影为 Run 不存在。Owner 校验失败前不得访问 Snapshot Repository 或 ChatRun Repository，避免通过时序和错误差异枚举 Run。

### ADR-WB-DYN-010：Run Mode 由冻结 Snapshot 授权

每个 `WorkbenchStageSnapshot` 保存非空 `allowedRunModes`：

- 只有一种模式时，客户端自动采用；
- 有两种模式时，客户端初始不选择，必须由用户明确选择；
- 后端重新校验提交模式属于 Snapshot；
- Run Mode 进入提交指纹，模式变化会使旧失败请求指纹失效。

不得固定使用 `MODIFY_WORKSPACE`，不得按 Stage 名称猜测模式，也不得从当前 Catalog 重新读取模式。

### ADR-WB-DYN-011：Runtime Compatibility 只有一个配置来源

Run Preparation 从 `WorkbenchRunPreparationSettings.getRuntimeCompatibility()` 取得 Runtime Compatibility，并传给 `WorkbenchStageCapabilityResolver`。该值必须与公共 `CodexRuntimeCompatibilityMatrix` 的唯一版本一致。

系统不生成 Stage 专属版本字符串，也不维护多个可接受版本分支。Artifact 与 Runtime 版本不匹配时失败关闭。

### ADR-WB-DYN-012：事务提交后才能启动 Runtime

Run 提交事务必须原子写入 Workbench 状态、ChatRun、Stage Run Snapshot、Prompt Payload 和附件绑定。只有事务成功提交后才能启动外部 Runtime；提交失败不得产生外部执行。

### ADR-WB-DYN-013：终态副作用基于提交后的事实

Run 进入终态时，在事务内：

- 释放 Stage 活动 Run 引用；
- 写模式 Run 同时释放 Workbench 写租约；
- 将本 Run 使用的 Stage 上传附件转为 `RELEASE_PENDING`；
- 持久化终态与恢复事实。

事务提交成功后才记录 Stage-only Telemetry。重启恢复只协调持久化状态，不自动重放外部 Runtime 或其他副作用。

### ADR-WB-DYN-014：Stage-only 直接切换

Workbench 没有待迁移数据。Schema、领域模型、接口和前端均只实现 Dynamic Stage：不创建或转换 Phase 数据，不保留旧 API 请求适配，不提供模型判别工厂，也不恢复旧浏览器存储结构。

### ADR-WB-DYN-015：Global Context 是独立聚合目标

完整 Global Context 由 WorkbenchContext 管理发布目录与版本，Stage Run 只读取已发布资料，不能把当前 Workspace 文件列表当作已发布上下文。

当前 `WorkbenchContextManifestQuery` 只返回确定性空 Manifest。不得通过扫描文件或读取普通聊天交接表来补齐上下文。

拟议修订（待评审、尚未实现）：Context 目录区分 REPOSITORY_FILE 与 MANAGED_ARTIFACT，按第 13 节执行各自发布、Hash 和正文读取规则。ContextVersion 只标识目录变更；目标会话代次的 StageRunInput 独立绑定精确成果版本，Manifest 不拥有选择权，也不能替代缺失输入。首期可只实现托管成果发布，文件 Global Context 可继续独立落地。已有无发布记录的工作台保留空 Manifest。

## 6. Stage Catalog 模型

### 6.1 Definition、Draft 与 Revision

`WorkbenchStageDefinition` 保存稳定 Definition Identifier、当前 Published Revision 引用、可选 Draft 与 Disabled 状态。

`WorkbenchStageDraft` 是可编辑工作副本，不是发布事实。Draft 内容至少包含：

- 显示名称与说明；
- `sequenceNumber`；
- Rules；
- Command 选择；
- Skill 选择；
- MCP Server 选择；
- `allowedRunModes`。

`WorkbenchStageDefinitionRevision` 是发布事实。发布时必须一次性校验所有引用、归档 Artifact、计算 Snapshot 内容 Hash、推进 Catalog Version，并删除已发布 Draft。

### 6.2 Catalog 不变量

- Definition Identifier 稳定且唯一；
- Revision Number 单调递增；
- 当前 Published 且未 Disabled 的 `sequenceNumber` 唯一；
- Published Revision 不允许更新或删除其业务内容；
- Disabled Definition 不允许被新 Workbench 选择；
- Disabled 不影响引用其已发布 Revision 的已有 Workbench；
- Catalog Version 冲突必须拒绝，不能静默覆盖管理员并发修改。

### 6.3 Capability Source

Capability Source Configuration 只配置受信任的 Command 目录、Skill 目录与规范化 MCP 定义来源。保存前进行探测和校验；MCP Secret 只保存引用，不保存明文。

Skill 目录同时支持平台 `manifest.yml` 包和标准 Codex Skill。标准 Codex Skill 通过根目录下递归发现的 `SKILL.md` 识别，使用 frontmatter 的 `name`、`description` 构造 Catalog 项，并将 Skill 目录内的普通文件纳入 Package Hash；没有业务版本时使用完整 SHA-256 的 Base64URL 表示生成内容派生版本。`AGENTS.md`、`CLAUDE.md` 和符号链接不作为 Skill 包内容读取，配置目录的 Trust Source 是不可由 Skill 文件覆盖的权威事实。同目录存在 `manifest.yml` 时优先使用平台包格式，不重复导入其 `SKILL.md`。

来源配置更新只影响之后的发现与发布，不修改已归档 Artifact。

## 7. Workbench 聚合

### 7.1 创建

唯一创建入口构造非空 Stage 集合：

```java
Workbench.create(
    ...,
    List<WorkbenchStageState> stages,
    Instant now
)
```

每个 Stage State 包含不可变 `WorkbenchStageSnapshot`、稳定 `stageInstanceIdentifier`、人工生命周期、Conversation History 和活动 Run 引用。

创建事务同时持久化：

- Workbench；
- Repository Scope；
- 有序 Stage Snapshot；
- 创建幂等 Receipt。

### 7.2 恢复

Repository 只从 Stage 表恢复聚合：

```java
Workbench.restore(
    ...,
    List<WorkbenchStageState> stages,
    WorkbenchStageRunReference activeWriteRunReference,
    ...
)
```

恢复时 Stage 集合为空、Snapshot Hash 损坏、重复 Stage Instance Identifier、无效活动引用或写租约不一致都必须失败关闭。

### 7.3 生命周期不变量

- Workbench 至少包含一个 Stage；
- Stage Snapshot 创建后不可替换；
- 每个 Stage 最多一个活动 Run；
- 每个 Workbench 最多一个活动写 Run；
- 写租约必须指向某个 Stage 的活动写 Run；
- Archive 前必须满足释放策略；
- Stage Complete、Reopen 与 Conversation Generation 由聚合方法表达，不在 Controller 或 SQL 中拼装规则。

## 8. Stage Conversation

每个 Stage 使用独立 `WorkbenchStageConversationHistory`，以 Generation 表达重启：

- 同一 Stage 只有最新 Generation 可接收新 Run；
- ChatSession 使用 `SessionKind.WORKBENCH_STAGE`；
- Context Identifier 为 `workbenchId:stageInstanceIdentifier`；
- 重启必须同时退役旧 Session、创建新 Session、更新 Workbench 和写入幂等 Receipt；
- 上述修改必须在同一事务完成；
- 重复 Idempotency Key 返回原结果，参数指纹冲突必须拒绝；
- 查询消息时必须校验 Owner、Workbench、Stage、当前 Generation、Session Kind、Context Identifier 与 Stage Origin。

Stage 从 `HUMAN_COMPLETED` Reopen 时：已有当前 Conversation 则回到 `IN_PROGRESS`；尚无 Conversation 则回到 `NOT_STARTED`。

## 9. Stage Run 提交

### 9.1 请求事实

Stage Run 请求至少包含：

- `stageInstanceIdentifier`；
- 用户消息；
- 可选 Command Invocation；
- 明确或自动确定的 Run Mode；
- 上传附件选择；
- Idempotency Key。

服务端不得接受 Stage Snapshot、能力内容、Runtime Compatibility、Repository Scope 或排序作为客户端事实。

### 9.2 Preparation 顺序

推荐编排顺序如下：

```text
加载并校验 Owner Workbench
→ 从聚合取得冻结 Stage Snapshot
→ 校验 Stage 当前可运行且无活动 Run
→ 校验 Run Mode
→ 从 Snapshot 解析 Command Invocation
→ 从 Artifact Registry 解析 Rule、Skill、MCP
→ 校验所有内容 Hash 与 Runtime Compatibility
→ 查询已发布 Context Manifest
→ 获取 Repository Scope 与 Workspace Snapshot
→ 校验并绑定 Stage 上传附件
→ 组合 Prompt Parts
→ 生成提交指纹和持久化计划
```

### 9.3 Command

在线 Command 查询只读取 Workbench 内冻结的 Stage Snapshot，并通过 Artifact Registry 返回该 Stage 授权的 Command。不得使用当前 Workspace 的 Slash Command 发现结果。

Command Invocation 必须精确匹配 Stage Snapshot 内的 Command Identifier 与 Version。展开后的内容进入 Prompt Payload 与 Run Snapshot，确保审计和重试稳定。

### 9.4 Capability Binding

`ResolvedCapabilityBinding` 记录实际使用的 Rule、Skill、MCP、拒绝项、Hash、Runtime Compatibility 和解析事实。Run 启动后不随来源配置、Catalog 或 Stage 发布变化。

Artifact 缺失、内容 Hash 或 Payload Hash 不匹配、MCP 授权不完整、Skill 依赖不满足、Runtime 版本不支持时均拒绝启动。

### 9.5 Prompt

Prompt 由有序 `PromptPartSnapshot` 组成，至少覆盖：

- Stage 指令与 Rules；
- 用户消息与 Command 展开；
- Context Manifest；
- Repository Scope 与 Workspace 事实；
- Attachment Reference；
- Runtime Enforcement。

Snapshot 保存每部分类型、内容 Hash 和最终 Payload，使 Run History 不依赖当前文件或配置重建。

### 9.6 提交事务与幂等

提交指纹必须包含所有会改变执行语义的请求事实，尤其包括 Stage、Conversation Generation、用户消息、Command、Run Mode 与附件选择。

同一 Idempotency Key 且指纹相同返回原提交结果；同一 Key 但指纹不同返回冲突。事务内取得聚合版本与写租约，避免并发 Run 绕过单活动约束。

## 10. Run 读取、SSE 与 Stop 授权

`WorkbenchRunAccessResolver` 是 Owner Run 访问的统一授权边界。它必须执行 ADR-WB-DYN-009 的固定顺序。

成功授权要求同时满足：

- Workbench 存在且 Actor 是 Owner；
- Run ID 合法；
- Stage Run Snapshot 属于该 Workbench；
- ChatRun 存在；
- Run Origin 为 `WORKBENCH`；
- Session Kind 为 `WORKBENCH_STAGE`；
- Snapshot Stage Instance Identifier、ChatRun Origin Reference 与请求上下文精确一致。

Run List、Detail、Events Page、Capability、SSE 与 Stop 不得各自实现宽松版本的校验。

SSE 重连使用持久化事件游标与 Retention Window。游标过期应返回明确的安全错误；不能跨 Run 或跨 Owner 读取事件。

## 11. Attachment

上传附件必须绑定 Owner、Workbench、Stage Instance Identifier 和当前 Conversation Generation。Attachment 状态机至少区分可用、已绑定、`RELEASE_PENDING` 与清理结果。

提交 Run 时：

- 只允许选择当前 Stage、当前 Generation、当前 Owner 的可用附件；
- 校验媒体类型、大小、内容签名、数量与配额；
- 符号链接、路径逃逸或存储边界不一致时拒绝；
- 绑定事实进入 Run Snapshot 与 Prompt Payload。

Run 终态后附件只进入 `RELEASE_PENDING`，由清理服务依据生存期限执行物理删除。清理必须幂等，失败可重试且不改变 Run 终态。

## 12. 终态与重启恢复

### 12.1 正常终态

ChatRun Terminal Participant 接收成功、失败、取消等终态后，使用同一事务协调 ChatRun 与 Workbench Stage 状态。事务提交前不得发送 Stage Telemetry。

提交成功后的遥测只包含低基数字段：

```java
runTerminal(RunMode mode, String status, Duration duration)
```

不得附加固定工作单元标签或高基数 Stage Instance Identifier。

### 12.2 Server Restart

独立 JVM 恢复时，对遗留活动 Workbench Run 标记 `INTERRUPTED / SERVER_RESTARTED`，删除 Runtime Handle，释放 Stage 活动 Run 和写租约，并推进附件终态。恢复不得自动重启 Runtime，不得重新发送外部命令。

恢复对账必须幂等；重复启动或管理员重复 reconcile 不能重复释放、重复审计或产生新的执行。

## 13. Global Context 目标设计

第 13.1—13.4 节为 2026-09-08 的拟议修订，尚未实现；第 13.5 节记录当前基线。方案中的数据表、引用 JSON 与验收详见[开发流程方案第 6—8 节](../designs/workbench-agent-baselines-and-development-flow.md)。

### 13.1 聚合边界

WorkbenchContext 管理文档标识、来源类型、发布版本、ContextVersion 与 Owner 发布事实。聚合只引用 Workbench、来源 Stage／Run 标识，不持有 Workbench 聚合对象。

来源类型及职责：

- REPOSITORY_FILE：受 Repository Scope 约束的 DocumentReference；由文件发布流程核实路径、内容与 Hash。
- MANAGED_ARTIFACT：托管成果的 artifactId／revision；由契约发布流程核实候选 JSON、版本、就绪条件与 Hash，不调用文件 Gateway。
- StageRunInput：目标阶段代次的固定输入，属于交接／Run Binding，不由 Context 目录中的“最新版本”决定。Context 中发布其他资料不会改写它。

首期实现托管候选和版本存储，文件候选／正文保留独立后续路线，不在托管表中伪造文件内容。引用 VO 是封闭的两种变体；DocumentReference 本身仍只表达 repositoryKey 与 relativePath。

### 13.2 文档发布

两类来源分别发布，共用目录版本的原子更新规则：

| 来源 | 发布前核实 | 发布内容与 Hash |
| --- | --- | --- |
| REPOSITORY_FILE | Owner 选择文件或确认文件 Candidate；通过 ScopedDocumentGateway 在 Scope 内重读，不信任候选旧 Hash | 原始文件字节的 SHA-256、逻辑路径和文档版本；确认期间变化须报告冲突，不能把候选旧 Hash 当新发布事实 |
| MANAGED_ARTIFACT | 从精确来源 Run 收集契约候选；Owner 确认候选版本时重读库内 JSON、检查契约与阻塞业务问题 | 不可变规范 JSON 及内容 Hash；Hash 包含 managed-artifact-content@1 与 contractId；Markdown 是保存模板版本对应的阅读投影 |

Agent 只提出候选，不能自报用户确认状态。规范 JSON 编码和 framing 规则以开发流程方案第 6.2 节为唯一合同。每个新发布版本推进 ContextVersion；同一候选的幂等重放复用原版本。

首期“确认并进入技术设计”在同一事务完成托管版本发布、交接记录、固定输入与目标 Run 提交。目标预检或提交失败则整体回滚；文件发布入口不作为该交接的前置依赖。

### 13.3 Revision 与 stale

文件的发布／显式刷新产生新版本并推进 ContextVersion；文件内容变化只形成 CONTENT_CHANGED 观察，丢失或不可读分别为 MISSING／UNREADABLE，不能自动替换 Published Hash。单次观察更新不等于发布。文件撤回改变目录可见性与版本。

托管 JSON 已不可变；发布 v2 不使 v1 内容 stale。v1 的状态仍为 CURRENT；若 v1 缺失或 Hash 不符，按完整性错误拒绝读取，不回退到 v2 或文件。新版本提示属于页面目录投影，不能复用 CONTENT_CHANGED 表示。

活动 Run 使用已冻结清单与 Prompt；同一目标会话代次的后续 Run 使用同一固定输入版本。采用新需求须显式重启目标会话代次并重新交接，目录更新不触发该操作。被 Run 引用的托管成果版本禁止物理删除。

### 13.4 Manifest

Run 的 GLOBAL_CONTEXT 只注入已发布共享资料的有界元数据：ContextVersion、来源 Stage／Run、名称／说明、有类型 reference、Published Hash 与 ContentState。`context_documents_json` 保存这份共享清单；旧裸数组文件形态与 @2 有类型元素的兼容规则见开发流程方案第 7.4 节。

需要需求输入的阶段另用 BOUND_STAGE_INPUT 注入该代次固定成果正文，绑定记录保存 artifactId、revision、Hash 和代次。共享清单投影剔除同 artifactId 的所有条目，不能通过较新的目录版本覆盖、补齐或重复注入固定输入。contextHash 与 input bindingHash 分别计算，完整 Prompt Hash 覆盖两者。

正文读取先校验 Owner、工作台与精确 Run Binding，再按来源分派：文件经 ScopedDocumentGateway 校验 Scope、路径、大小和当前字节 Hash，变化时拒绝返回新内容充当旧版；托管成果按外层工作台＋artifactId＋revision＋Hash 读取库内不可变正文。M1 的固定正文在 prepare 保存进私有 Prompt Payload，启动不重新查询“最新成果”。

共享目录、固定输入和正文 Hash 任一不一致都失败关闭，禁止用伪造路径或空 Manifest 掩盖错误。按需读取继续记录受控遥测，不把文档正文或秘密放入指标标签。

### 13.5 当前基线

当前只有 `WorkbenchContextManifest` 值对象和空查询实现。它始终提供版本 0、空文档集合和确定性 Prompt Content。以下能力仍未实现：

- Context Repository 与持久化表；
- Owner Context API；
- Candidate API；
- Document Revision 与 Published Hash 授权；
- Run 绑定后的正文读取授权；
- 前端 Context Drawer。

这些缺口完成前，TD-11 保持实施中。

## 14. 在线 API 合同

### 14.1 Owner Workbench

```http
POST /api/workbenches
GET  /api/workbenches
GET  /api/workbenches/{workbenchId}
POST /api/workbenches/{workbenchId}/archive
POST /api/workbenches/{workbenchId}/stages/{stageInstanceIdentifier}/complete
POST /api/workbenches/{workbenchId}/stages/{stageInstanceIdentifier}/reopen
```

### 14.2 Stage Conversation 与 Attachment

```http
GET    /api/workbenches/{workbenchId}/stages/{stageInstanceIdentifier}/conversation/messages
POST   /api/workbenches/{workbenchId}/stages/{stageInstanceIdentifier}/conversation
POST   /api/workbenches/{workbenchId}/stages/{stageInstanceIdentifier}/conversation/restart
POST   /api/workbenches/{workbenchId}/stages/{stageInstanceIdentifier}/attachments
DELETE /api/workbenches/{workbenchId}/stages/{stageInstanceIdentifier}/attachments/{attachmentId}
```

实际 Conversation 基础路径以 Controller 的 Stage 路径声明为准；客户端不得构造 Phase 路径。

### 14.3 Stage Run 与 History

```http
GET  /api/workbenches/{workbenchId}/stages/{stageInstanceIdentifier}/commands
POST /api/workbenches/{workbenchId}/stages/{stageInstanceIdentifier}/runs
GET  /api/workbenches/{workbenchId}/runs
GET  /api/workbenches/{workbenchId}/runs/{runId}
GET  /api/workbenches/{workbenchId}/runs/{runId}/events-page
GET  /api/workbenches/{workbenchId}/runs/{runId}/capability
GET  /api/workbenches/{workbenchId}/runs/{runId}/events
POST /api/workbenches/{workbenchId}/runs/{runId}/stop
```

### 14.4 Catalog 与 Admin

```http
GET  /api/workbench/stage-definitions

GET  /api/admin-settings/workbench/capability-sources
POST /api/admin-settings/workbench/capability-sources/validation
PUT  /api/admin-settings/workbench/capability-sources

GET  /api/admin-settings/workbench/stage-definitions
GET  /api/admin-settings/workbench/stage-definitions/{definitionIdentifier}
POST /api/admin-settings/workbench/stage-definitions
PUT  /api/admin-settings/workbench/stage-definitions/{definitionIdentifier}/draft
POST /api/admin-settings/workbench/stage-definitions/{definitionIdentifier}/publish
POST /api/admin-settings/workbench/stage-definitions/{definitionIdentifier}/disable

GET  /api/admin/workbenches
GET  /api/admin/workbenches/{workbenchId}
GET  /api/admin/workbenches/{workbenchId}/runs
GET  /api/admin/workbenches/{workbenchId}/runs/{runId}
POST /api/admin/workbenches/{workbenchId}/runs/{runId}/stop
POST /api/admin/workbenches/{workbenchId}/runs/{runId}/reconcile
```

Admin Run 访问使用独立管理员授权和审计，不复用 Owner 身份；仍必须校验 Run 与 Workbench、Stage Origin 精确一致。

## 15. Stage-only Schema

新库的 Workbench 核心表为：

```text
workbench_capability_source_configuration
workbench_command_definition_revision
workbench_skill_package_revision
workbench_mcp_server_definition_revision
workbench_stage_catalog
workbench_stage_definition
workbench_stage_draft
workbench_stage_definition_revision
workbench_stage_definition_command
workbench_stage_definition_skill
workbench_stage_definition_mcp_server
workbench
workbench_repository_scope
workbench_stage
workbench_stage_conversation
workbench_stage_run_snapshot
workbench_stage_run_prompt_payload
workbench_stage_uploaded_attachment
workbench_stage_conversation_restart_receipt
workbench_creation_request
workbench_admin_audit
```

Schema 不创建固定工作单元、交接、专属评审、能力覆盖、通用 Workbench Run Snapshot 或类型化高影响操作表。

SQLite Repository 必须使用真实 SQLite 测试以下事实：

- 全新 Schema 只存在 Stage 模型表；
- Stage Snapshot JSON 与 Hash 完整往返；
- Stage 顺序稳定；
- Conversation Generation 与当前引用稳定；
- 活动 Stage Run 与 Workbench 写租约一致；
- Prompt Payload、Attachment 与 Restart Receipt 精确绑定；
- 乐观锁冲突不会部分写入。

## 16. 前端合同

前端以 `WorkbenchDetail.stages[]` 为唯一导航来源，不维护固定 Stage 数组，也不按名称赋予行为。

创建页：

- 读取 Published Stage 列表与 Catalog Version；
- 至少选择一个 Stage；
- 只提交 Definition Identifier 集合；
- 展示顺序完全采用服务端响应。

Workbench 页：

- 当前选择使用 Stage Instance Identifier；
- Conversation、Command、Attachment 和 Run 请求全部携带 Stage Instance Identifier；
- 唯一 Run Mode 自动选择，两种模式要求显式选择；
- Run Mode 进入失败请求重试指纹；
- 实时事件与 History 使用 Stage-only Envelope；
- 文件事件通过稳定 `data-test` 与文档引用呈现；
- 不读取旧浏览器键值来构造固定工作单元状态。

当前尚未实现 Global Context Drawer，因此 UI 不得伪造空文档以外的已发布 Context。

## 17. 错误、安全与信息投影

### 17.1 Owner 错误投影

Run 访问的以下情况统一返回 Run 不存在：

- Workbench 不存在；
- Actor 不是 Owner；
- Stage Instance Identifier 错误；
- Run ID 格式错误；
- Snapshot 不存在或属于其他 Workbench；
- ChatRun 不存在；
- Run Origin、Session Kind 或 Origin Reference 不匹配。

日志只记录安全标识或不可逆摘要，不输出 Prompt、Secret、Token、附件内容或绝对路径。

Owner 工具时间线可以展示当前 Run 的 SHELL 命令正文和输出，但必须先按本轮物化 Secret
脱敏；命令正文有界，输出最多保留 2000 字符并显式标记截断。该内容不得进入 Admin
Workbench 投影或服务日志。

### 17.2 Repository Scope 与路径

`MODIFY_WORKSPACE` 只授权冻结 Repository Scope 内的普通文件修改。所有 Document 与 Attachment 路径必须规范化，并防御绝对路径、`..`、符号链接、链接竞争和边界外真实路径。

## 18. 并发与一致性

必须覆盖以下冲突：

- Catalog Version 过期；
- Stage 发布顺序重复；
- Workbench 创建幂等 Key 指纹冲突；
- 同一 Stage 并发提交 Run；
- 两个 Stage 并发申请写租约；
- Conversation Restart 与 Run 提交竞争；
- Run Stop 与 Runtime Terminal 竞争；
- Server Restart Recovery 与正常终态竞争；
- Attachment 删除、绑定和清理竞争；
- Admin Reconcile 重复执行。

原则是持久化事实单调、外部副作用在提交后发生、重试不重复执行。

## 19. Telemetry

保留的 Workbench 遥测：

```text
workbenchCreated
runTerminal
writeConflict
sseReconnect
eventLag
capabilityResolution
capabilityVersionChanged
workspaceScopeViolation
documentRead
recoveryReconciliation
```

Telemetry 禁止使用高基数 Stage Instance Identifier 作为 Prometheus Label，也不保留 Handoff Conflict 或类型化 Operation 指标。

## 20. 测试策略与验收

### 20.1 领域层

- Catalog Draft、Publish、Disable、Sequence 与 Version 不变量；
- Workbench 非空 Stage、Stage 生命周期、活动 Run 与写租约；
- Stage Conversation Generation；
- Run Mode 与 Stage Snapshot 授权；
- exact Stage Origin；
- Capability Artifact Hash 与 Runtime Compatibility；
- Prompt 与空 Context Manifest 确定性；
- 终态释放。

领域测试不模拟聚合，不启动 Spring。

### 20.2 应用层

- 创建、Run Preparation、Submission 与提交后 Runtime 启动顺序；
- Owner-first：Owner 失败前 Repository 零访问；
- Run List、Detail、SSE、Capability 与 Stop 的统一授权；
- Conversation Restart 原子编排；
- Attachment 绑定和终态释放；
- Admin Stop 与 Reconcile 审计；
- Empty Context Manifest 查询。

### 20.3 基础设施层

- 使用真实 SQLite 验证 Stage-only Schema、Repository、Query、Run Submission Transaction；
- 使用临时文件系统验证 Artifact Registry、Attachment 和安全路径；
- 使用 Runtime 替身验证命令分类（TEST/BUILD 进度事件），不调用真实登录态命令行工具。

### 20.4 接口层

- Stage Identifier、Run Mode、Idempotency Key 和请求边界校验；
- Owner 与 Admin 安全错误投影；
- Stage-only 响应 Envelope；
- SSE 状态码、游标和断线重连。

### 20.5 前端与浏览器

- Vitest 覆盖动态导航、Run Mode、重试指纹、事件投影、History 与 Attachment；
- Mocked Workbench E2E 覆盖 Owner 主链；
- Mocked Admin E2E 覆盖 Capability Source 与 Stage Catalog；
- 独立端口、临时 SQLite 的真实 E2E 覆盖只读与可写 Stage、SSE、测试事件和文件事件；
- 独立 JVM 集成测试覆盖 Server Restart Recovery。

## 21. 完成定义

TD-11 完成要求同时满足：

1. 领域、Schema、API 与前端只有 Dynamic Stage 模型；
2. Catalog 发布与不可变 Artifact 闭环通过；
3. Workbench 创建、Conversation、Attachment、Run、History、SSE、Stop、Admin 与恢复门禁通过；
4. Owner-first 授权及错 Origin 安全投影有回归测试；
5. Runtime Compatibility、Run Mode、Repository Scope 有边界测试；
6. 完整 Global Context 聚合、Owner API、Candidate、Repository、Document Gateway 授权和前端 Drawer 已实现；
7. 后端、`frontend/`、`tests/` 与真实浏览器门禁全部通过；
8. 文档与发布状态反映当前验证证据。

在第 6 项未完成前，即使 Dynamic Stage 主链全部为绿，状态仍为“实施中”，不能标记 Ready。
