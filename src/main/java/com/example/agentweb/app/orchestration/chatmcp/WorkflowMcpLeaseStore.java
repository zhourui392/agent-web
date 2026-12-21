package com.example.agentweb.app.orchestration.chatmcp;

import java.util.Optional;

/**
 * 并行任务对话 MCP 临时租约存储端口。
 *
 * @author zhourui
 * @since 2026-12-21
 */
public interface WorkflowMcpLeaseStore {

    /**
     * 签发并返回新的随机 Bearer 令牌。
     *
     * @param lease 租约上下文
     * @return 随机令牌字符串
     */
    String issue(WorkflowMcpLease lease);

    /**
     * 校验令牌是否有效且未过期。
     *
     * @param token Bearer 令牌
     * @return 有效租约
     */
    Optional<WorkflowMcpLease> verify(String token);

    /**
     * 按运行 ID 吊销关联租约。
     *
     * @param runId 运行 ID
     */
    void revokeByRunId(String runId);
}
