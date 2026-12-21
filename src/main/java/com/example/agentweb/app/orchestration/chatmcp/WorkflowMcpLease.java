package com.example.agentweb.app.orchestration.chatmcp;

import java.time.Instant;

/**
 * 绑定单次普通对话运行的并行任务 MCP 临时租约。
 *
 * @param runId      运行 ID
 * @param sessionId  会话 ID
 * @param userId     当前登录用户 ID
 * @param admin      是否为管理员
 * @param workingDir 会话工作目录
 * @param expiresAt  过期时间
 * @author zhourui
 * @since 2026-12-21
 */
public record WorkflowMcpLease(
        String runId,
        String sessionId,
        String userId,
        boolean admin,
        String workingDir,
        Instant expiresAt) {

    /**
     * 判断租约在指定时刻是否已过期。
     *
     * @param now 当前时刻
     * @return {@code true} 表示已过期
     */
    public boolean isExpired(Instant now) {
        return expiresAt == null || now == null || !now.isBefore(expiresAt);
    }
}
