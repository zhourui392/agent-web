# 功能说明

## 对话与会话

- **Codex 对话** — 通过 `codex exec --json` 执行本机任务。已保存的 Claude 会话仍可查看。
- **Antigravity 对话** — 通过未修改的官方 `agy --input-format stream-json --output-format stream-json` 执行本机任务（支持本机登录态或 Profile 级 `GEMINI_API_KEY`）。
- **Web 化交互与实时流式** — 聊天界面直连 CLI 代理，SSE 流式推送，Codex 事件自动归一化到统一前端契约。
- **可恢复聊天流** — 页面统一通过 `ChatRun` 后台执行，和浏览器连接解耦；支持 `Last-Event-ID` 回放、刷新恢复、断网重连、多标签页订阅和显式停止。
- **会话管理** — 多会话隔离，每个会话绑定独立工作目录与 Agent 类型，支持 resume 续接、回退重开。
- **会话持久化** — SQLite 落库并使用内存 L1 缓存，服务重启不丢历史。
- **会话反馈** — 对结果打分和评论，作为知识精炼与召回的质量信号。
- **图片与文件上下文** — 聊天框支持粘贴或上传图片与文件，内容落入工作空间 `upload_pic/`，并自动加入消息上下文供 Agent 读取。
- **文件系统浏览** — 支持目录浏览、文件上传、下载和删除，统一受 `agent.fs.roots` 白名单约束。
- **只读对话分享** — 可生成公开链接免登录查看历史；分享页不能续聊、不能启动 Agent，也不暴露工作目录。
- **定时任务** — Cron 表达式驱动定时 Agent 任务，每次触发产出一条独立会话。
- **Git Worktree** — 按分支切换工作空间，支持嵌套工作空间布局、一键更新全部 worktree 和分支名校验。
- **Slash Commands** — 默认扫描工作目录下的 `.codex/skills`，并展开配置目录中的自定义命令。
- **AgentRun 统一 Prompt 组装** — 各执行入口经 `app/agentrun/` 应用层管线装配 prompt：环境约束 → workspace 上下文 → 知识预召回 → 历史 RAG → 用户问题 → 输出格式；六段可开关、可降级、可观测，并记录 SHA-256 prompt hash。
- **NATIVE 进程内诊断 Agent** — 用户可在普通聊天手动选择只读诊断运行时；以 AgentKit 0.2.1 普通 JAR 集成，复用 ChatRun、SQLite checkpoint 与可恢复 SSE，不启动 AgentKit CLI。

## 知识精炼与召回

Knowledge Refinery 默认关闭：

- **自动沉淀** — 静默会话自动评分后通过 embedding 写入向量库。
- **RAG 召回** — 前端“RAG 召回”开关开启时，每条消息自动召回历史结论并加入上下文；使用余弦硬闸和向量、triggerSignals Jaccard、时间衰减三维融合重排。
- **召回指标分析** — 保存逐次召回明细和命中 chunk 统计，供阈值校准。

## 平台运维

- **管理台** — `/admin` 使用数据库 `ADMIN` 角色鉴权，提供使用概览、对话浏览、用户账号创建、RAG 语料维护、运行时设置和子 Agent 管理。
- **每用户 Git 身份** — 各用户配置自己的 Git identity 与 SCM 凭据；密码加密存储且不回显，用于交付提交归属与解析凭据链。
