package com.example.agentweb.app.runtime.port;

import lombok.Builder;
import lombok.Getter;

import java.util.Arrays;

/**
 * 仅向普通对话主进程（Codex / Antigravity）注入的内置并行任务 MCP 绑定信息。
 *
 * <p>临时 Bearer 令牌存储在可变 {@code char[]} 中，不在 {@link #toString()} 中输出，
 * 进程启动后由调用方立即清理。</p>
 *
 * @author zhourui
 * @since 2026-12-21
 */
@Getter
public final class WorkflowMcpBinding {

    /** 注册到 CLI 的默认内置 MCP 服务标识。 */
    public static final String DEFAULT_SERVER_ID = "agent_workflow";
    /** 传递给 Codex 子进程的默认令牌环境变量名。 */
    public static final String DEFAULT_TOKEN_ENV_VAR = "AGENT_WEB_WORKFLOW_TOKEN";
    /** MCP 启动超时默认秒数。 */
    public static final int DEFAULT_STARTUP_TIMEOUT_SECONDS = 15;
    /** MCP 单次工具调用超时默认秒数。 */
    public static final int DEFAULT_TOOL_TIMEOUT_SECONDS = 60;
    /** 默认自动批准策略（仅限受控 loopback 工具）。 */
    public static final String DEFAULT_APPROVAL_MODE = "approve";

    private final String serverId;
    private final String endpoint;
    private final String tokenEnvVar;
    private final char[] token;
    private final int startupTimeoutSeconds;
    private final int toolTimeoutSeconds;
    private final String approvalMode;

    /**
     * 依据已校验规格构造并行任务 MCP 绑定对象。
     *
     * @param spec 不可变绑定规格
     */
    public WorkflowMcpBinding(Spec spec) {
        if (spec == null) {
            throw new IllegalArgumentException("spec must not be null");
        }
        this.serverId = isBlank(spec.serverId()) ? DEFAULT_SERVER_ID : spec.serverId().trim();
        this.endpoint = requireText(spec.endpoint(), "endpoint");
        this.tokenEnvVar = isBlank(spec.tokenEnvVar()) ? DEFAULT_TOKEN_ENV_VAR : spec.tokenEnvVar().trim();
        if (isBlank(spec.token())) {
            throw new IllegalArgumentException("token must not be blank");
        }
        this.token = spec.token().toCharArray();
        this.startupTimeoutSeconds = spec.startupTimeoutSeconds() > 0
                ? spec.startupTimeoutSeconds() : DEFAULT_STARTUP_TIMEOUT_SECONDS;
        this.toolTimeoutSeconds = spec.toolTimeoutSeconds() > 0
                ? spec.toolTimeoutSeconds() : DEFAULT_TOOL_TIMEOUT_SECONDS;
        this.approvalMode = spec.approvalMode() == null ? DEFAULT_APPROVAL_MODE : spec.approvalMode().trim();
    }

    /**
     * 返回临时租约令牌副本供子进程环境或临时 MCP 配置使用。
     *
     * @return Bearer 租约令牌字符串
     */
    public String copyToken() {
        return new String(token);
    }

    /**
     * 将内存中的令牌字符数组清零。
     */
    public void clearToken() {
        Arrays.fill(token, '\0');
    }

    @Override
    public String toString() {
        return "WorkflowMcpBinding{serverId='" + serverId
                + "', endpoint='" + endpoint
                + "', tokenEnvVar='" + tokenEnvVar
                + "', token='[REDACTED]'}";
    }

    private static String requireText(String value, String field) {
        if (isBlank(value)) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * {@link WorkflowMcpBinding} 构造规格。
     *
     * @param serverId              MCP 服务标识
     * @param endpoint              loopback HTTP MCP 端点 URL
     * @param tokenEnvVar           Bearer 令牌环境变量名
     * @param token                 临时 Bearer 租约令牌
     * @param startupTimeoutSeconds 启动超时秒数
     * @param toolTimeoutSeconds    工具调用超时秒数
     * @param approvalMode          Codex MCP 审批模式
     * @author zhourui
     * @since 2026-12-21
     */
    @Builder
    public record Spec(
            String serverId,
            String endpoint,
            String tokenEnvVar,
            String token,
            int startupTimeoutSeconds,
            int toolTimeoutSeconds,
            String approvalMode) {
    }
}
