package com.example.agentweb.app.runtime.port;

/**
 * 普通对话向运行时注入内置并行任务 MCP 租约与提示词引导的应用端口。
 *
 * @author zhourui
 * @since 2026-12-21
 */
public interface WorkflowChatMcpPort {

    /**
     * 当前是否启用了状态机并行任务能力。
     *
     * @return {@code true} 表示启用
     */
    boolean isEnabled();

    /**
     * 为指定对话运行签发一次性的 loopback MCP 绑定；功能关闭或缺少用户时返回 {@code null}。
     *
     * @param runId      运行 ID
     * @param sessionId  会话 ID
     * @param userId     当前登录用户 ID
     * @param workingDir 会话工作目录
     * @return MCP 绑定对象或 {@code null}
     */
    WorkflowMcpBinding issueBinding(String runId, String sessionId, String userId, String workingDir);

    /**
     * 吊销指定运行持有的全部并行任务 MCP 租约。
     *
     * @param runId 运行 ID
     */
    void revokeRun(String runId);

    /**
     * 生成注入到本轮对话提示词中的并行任务工具使用说明。
     *
     * @param workingDir 会话工作目录
     * @return 引导文本
     */
    String promptGuidance(String workingDir);
}
