# API 指南

完整端点、请求 DTO 和响应 DTO 以 [`src/main/java/com/example/agentweb/interfaces`](../src/main/java/com/example/agentweb/interfaces) 下各 `*Controller` 为准。本文件只说明稳定的认证和协议边界。

## 认证边界

- `/api/auth/login`、`/api/auth/status`、只读分享和静态资源是公开入口。
- 聊天、文件、定时任务、普通 worktree 和用户 Git 配置等接口要求数据库用户会话。
- `/api/metrics/*`、`/api/refinery/*`、`/api/admin*` 等管理能力在普通会话认证后继续校验 `ADMIN` 角色。
- 普通会话默认按用户隔离；删除会话只允许 owner 执行。

## ChatRun 与 SSE

页面聊天先提交后台 Run，再订阅事件：

```text
POST /api/chat/session/{id}/runs
Idempotency-Key: <客户端生成的幂等键>

GET /api/chat/runs/{runId}/events
Last-Event-ID: <最后确认的事件序号>
```

提交接口要求长度不超过 128 的 `Idempotency-Key`，成功时返回 `202 Accepted`。客户端断线后使用指数退避重连，并通过 `Last-Event-ID` 回放未确认事件；游标早于最早保留事件时返回 `410 EVENT_CURSOR_EXPIRED`，客户端应重新加载消息和 Run 状态。Run 的 `PENDING / RUNNING / CANCEL_REQUESTED` 与各终态由服务端持久化，停止命令保持幂等。旧 POST SSE、session status 和 session stop 入口已经移除。

## 聊天模式的能力来源

管理员可通过 `/api/admin-settings/capability-sources` 查询和更新能力来源。用 `POST /api/admin-settings/capability-sources/validation` 验证配置，用 `PUT` 更新配置时携带 `If-Match` 版本。
