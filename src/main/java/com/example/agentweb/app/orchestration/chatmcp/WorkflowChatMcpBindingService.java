package com.example.agentweb.app.orchestration.chatmcp;

import com.example.agentweb.app.orchestration.inbox.WorkflowPlanDeps;
import com.example.agentweb.app.runtime.port.WorkflowChatMcpPort;
import com.example.agentweb.app.runtime.port.WorkflowMcpBinding;
import com.example.agentweb.domain.auth.UserAccount;
import com.example.agentweb.domain.auth.UserAccountRepository;
import com.example.agentweb.domain.auth.UserRole;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

/**
 * 并行任务对话 MCP 的租约签发、吊销与提示词引导实现。
 *
 * @author zhourui
 * @since 2026-12-21
 */
@Service
public class WorkflowChatMcpBindingService implements WorkflowChatMcpPort {

    private static final Duration LEASE_TTL = Duration.ofHours(2);
    private static final String INTERNAL_MCP_PATH = "/internal/mcp/workflow";
    private static final int DEFAULT_SERVER_PORT = 18092;

    private final WorkflowPlanDeps deps;
    private final WorkflowMcpLeaseStore leaseStore;
    private final UserAccountRepository userAccountRepository;
    private final Clock clock;
    private int serverPort = DEFAULT_SERVER_PORT;
    private String contextPath = "";

    /**
     * 构造并行任务对话 MCP 绑定服务。
     *
     * @param deps                  状态机依赖与特性开关
     * @param leaseStore            临时租约存储
     * @param userAccountRepository 用户仓储（解析管理员身份）
     * @param clock                 时钟
     */
    public WorkflowChatMcpBindingService(WorkflowPlanDeps deps,
                                         WorkflowMcpLeaseStore leaseStore,
                                         UserAccountRepository userAccountRepository,
                                         Clock clock) {
        this.deps = Objects.requireNonNull(deps, "deps");
        this.leaseStore = Objects.requireNonNull(leaseStore, "leaseStore");
        this.userAccountRepository = Objects.requireNonNull(userAccountRepository, "userAccountRepository");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * 配置本机监听端口。
     *
     * @param serverPort HTTP 端口
     */
    @Value("${server.port:18092}")
    public void setServerPort(int serverPort) {
        this.serverPort = serverPort;
    }

    /**
     * 配置 Servlet 上下文路径。
     *
     * @param contextPath 上下文路径
     */
    @Value("${server.servlet.context-path:}")
    public void setContextPath(String contextPath) {
        this.contextPath = contextPath == null ? "" : contextPath.trim();
    }

    @Override
    public boolean isEnabled() {
        return deps.stateMachineEnabled();
    }

    @Override
    public WorkflowMcpBinding issueBinding(String runId, String sessionId, String userId, String workingDir) {
        if (!isEnabled() || isBlank(runId) || isBlank(userId)) {
            return null;
        }
        boolean admin = userAccountRepository.findById(userId.trim())
                .map(UserAccount::getRole)
                .map(role -> role == UserRole.ADMIN)
                .orElse(false);
        WorkflowMcpLease lease = new WorkflowMcpLease(
                runId.trim(),
                sessionId == null ? "" : sessionId.trim(),
                userId.trim(),
                admin,
                workingDir == null ? "" : workingDir.trim(),
                clock.instant().plus(LEASE_TTL));
        String token = leaseStore.issue(lease);
        return new WorkflowMcpBinding(WorkflowMcpBinding.Spec.builder()
                .serverId(WorkflowMcpBinding.DEFAULT_SERVER_ID)
                .endpoint(buildEndpoint())
                .tokenEnvVar(WorkflowMcpBinding.DEFAULT_TOKEN_ENV_VAR)
                .token(token)
                .build());
    }

    @Override
    public void revokeRun(String runId) {
        if (!isBlank(runId)) {
            leaseStore.revokeByRunId(runId.trim());
        }
    }

    @Override
    public String promptGuidance(String workingDir) {
        String rootHint = isBlank(workingDir) ? "（未设置）" : workingDir.trim();
        return """
                本对话已挂载受控内置 MCP 服务 `agent_workflow`，用于查询、提议和管理后台「并行任务」状态机交付任务（当前会话工作目录：%s）。
                可用工具：
                - `list_lane_services`：查询已启用的 Lane 服务与默认工作区根目录。
                - `propose_workflow_plan`：校验并行任务参数并生成任务草案（不会直接创建或启动状态机）。
                - `list_workflow_plans`：查看当前用户的并行任务列表与四桶计数。
                - `get_workflow_plan`：查看指定并行任务详情、乐观锁 `version`、澄清问题 `questionId`、产物和 Lane 信息。
                - `submit_workflow_clarification`：仅当用户在对话中明确要求代为提交澄清答复时调用（须先查询获取最新 `version` 与 `questionId`）。
                - `cancel_workflow_plan`：仅当用户在对话中明确要求取消某并行任务时调用（默认 `release_lane=false` 保留工作树）。
                重要规则：
                1. 当任务适合走多阶段异步并行交付（如跨模块开发、需要独立 Lane 隔离/方案评审/测试回环）或用户希望创建并行任务时，先按需调用 `list_lane_services`，再调用 `propose_workflow_plan`。
                2. 拿到 `propose_workflow_plan` 返回的 `draft` 后，必须在回复中原样输出一个围栏代码块（语言标签为 `workflow-plan-draft`）：
                   ```workflow-plan-draft
                   <将 draft JSON 原样放在这里>
                   ```
                   前端会自动把该代码块渲染为可编辑的确认卡片。
                3. 在用户点击卡片「确认创建并启动」前，严禁声称任务已经创建或已经启动。
                """.formatted(rootHint);
    }

    private String buildEndpoint() {
        String normalizedCtx = contextPath;
        if ("/".equals(normalizedCtx)) {
            normalizedCtx = "";
        } else if (!normalizedCtx.isEmpty() && !normalizedCtx.startsWith("/")) {
            normalizedCtx = "/" + normalizedCtx;
        }
        return "http://127.0.0.1:" + serverPort + normalizedCtx + INTERNAL_MCP_PATH;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
