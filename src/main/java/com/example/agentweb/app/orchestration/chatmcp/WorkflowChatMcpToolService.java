package com.example.agentweb.app.orchestration.chatmcp;

import com.example.agentweb.app.lane.LaneModels.LaneServiceProfileView;
import com.example.agentweb.app.lane.LaneServiceRegistryAppService;
import com.example.agentweb.app.orchestration.inbox.WorkflowConflictException;
import com.example.agentweb.app.orchestration.inbox.WorkflowFeatureDisabledException;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.ClarificationAnswer;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCancelRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowClarifyRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanDetail;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanListResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowTransitionResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxQueryService;
import com.example.agentweb.app.orchestration.inbox.WorkflowNotFoundException;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService.CancelOutcome;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanDeps;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 面向普通对话 {@code agent_workflow} MCP 的 6 个受控工具业务编排服务。
 *
 * @author zhourui
 * @since 2026-12-21
 */
@Service
public class WorkflowChatMcpToolService {

    private static final int MIN_LIST_LIMIT = 1;
    private static final int MAX_LIST_LIMIT = 50;
    private static final int DEFAULT_LIST_LIMIT = 20;
    private static final int MAX_RATIONALE_LENGTH = 500;
    private static final String DRAFT_FENCE_LANG = "workflow-plan-draft";

    private final WorkflowPlanAppService planAppService;
    private final WorkflowInboxQueryService queryService;
    private final WorkflowPlanDeps deps;
    private final LaneServiceRegistryAppService laneServiceRegistry;

    /**
     * 构造并行任务对话 MCP 工具服务。
     *
     * @param planAppService      状态机计划写侧应用服务
     * @param queryService        收件箱只读查询服务
     * @param deps                特性开关与路径策略依赖
     * @param laneServiceRegistry Lane 服务注册表应用服务
     */
    public WorkflowChatMcpToolService(WorkflowPlanAppService planAppService,
                                      WorkflowInboxQueryService queryService,
                                      WorkflowPlanDeps deps,
                                      LaneServiceRegistryAppService laneServiceRegistry) {
        this.planAppService = Objects.requireNonNull(planAppService, "planAppService");
        this.queryService = Objects.requireNonNull(queryService, "queryService");
        this.deps = Objects.requireNonNull(deps, "deps");
        this.laneServiceRegistry = Objects.requireNonNull(laneServiceRegistry, "laneServiceRegistry");
    }

    /**
     * 查询已启用的 Lane 服务与工作区根目录信息。
     *
     * @param lease 已校验租约
     * @return 服务列表结果
     */
    public WorkflowMcpToolResult listLaneServices(WorkflowMcpLease lease) {
        List<Map<String, Object>> services = new ArrayList<>();
        for (LaneServiceProfileView item : laneServiceRegistry.listServices()) {
            if (!item.enabled()) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("serviceId", item.serviceId());
            row.put("displayName", item.displayName());
            row.put("kind", item.kind());
            row.put("repoPath", item.repoPath());
            row.put("baseBranch", item.baseBranch());
            services.add(row);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("services", services);
        payload.put("sessionWorkingDir", lease.workingDir());
        payload.put("defaultWorkspaceRoot", deps.pathPolicy().defaultWorkspaceRoot().orElse(null));
        return WorkflowMcpToolResult.ok(payload);
    }

    /**
     * 校验参数并生成待用户确认的并行任务草案（绝不直接写入或启动状态机）。
     *
     * @param lease 已校验租约
     * @param cmd   草案建议参数
     * @return 包含 {@code draft} 与输出说明的结果
     */
    public WorkflowMcpToolResult proposeWorkflowPlan(WorkflowMcpLease lease, ProposeWorkflowDraftCommand cmd) {
        if (!deps.stateMachineEnabled()) {
            return WorkflowMcpToolResult.error("FEATURE_DISABLED", "State-machine orchestration is disabled");
        }
        try {
            Map<String, Object> draft = buildValidatedDraft(lease, cmd);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("draft", draft);
            payload.put("fenceLanguage", DRAFT_FENCE_LANG);
            payload.put("created", false);
            payload.put("instruction", "请把 draft JSON 原样放入 ```workflow-plan-draft 代码块返回给用户确认；用户点击确认前不要声称任务已创建。");
            return WorkflowMcpToolResult.ok(payload);
        } catch (RuntimeException ex) {
            return mapError(ex);
        }
    }

    /**
     * 查询当前租约用户的并行任务列表与四桶统计。
     *
     * @param lease  已校验租约
     * @param bucket 分桶过滤（为空默认 {@code ALL}）
     * @param limit  返回条数上限（自动收敛至 1..50）
     * @return 任务列表结果
     */
    public WorkflowMcpToolResult listWorkflowPlans(WorkflowMcpLease lease, String bucket, int limit) {
        try {
            String effectiveBucket = isBlank(bucket) ? "ALL" : bucket.trim();
            int effectiveLimit = clampLimit(limit);
            WorkflowPlanListResponse response = queryService.listPlans(
                    lease.userId(), lease.admin(), effectiveBucket, effectiveLimit, "mine");
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("counts", response.counts());
            payload.put("items", response.items());
            return WorkflowMcpToolResult.ok(payload);
        } catch (RuntimeException ex) {
            return mapError(ex);
        }
    }

    /**
     * 查询指定并行任务详情（非所有者且非管理员统一返回 {@code NOT_FOUND}）。
     *
     * @param lease  已校验租约
     * @param planId 任务 ID
     * @return 任务详情结果
     */
    public WorkflowMcpToolResult getWorkflowPlan(WorkflowMcpLease lease, String planId) {
        if (isBlank(planId)) {
            return WorkflowMcpToolResult.error("INVALID_ARGUMENTS", "plan_id is required");
        }
        WorkflowPlanDetail detail = queryService.getPlanDetail(planId.trim(), lease.userId(), lease.admin())
                .orElse(null);
        if (detail == null) {
            return WorkflowMcpToolResult.error("NOT_FOUND", "Workflow plan not found: " + planId);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("plan", detail);
        return WorkflowMcpToolResult.ok(payload);
    }

    /**
     * 代用户提交指定任务的澄清答复。
     *
     * @param lease           已校验租约
     * @param planId          任务 ID
     * @param expectedVersion 乐观锁版本
     * @param answers         澄清回答列表
     * @return 状态流转结果
     */
    public WorkflowMcpToolResult submitClarification(WorkflowMcpLease lease,
                                                     String planId,
                                                     Long expectedVersion,
                                                     List<ClarificationAnswer> answers) {
        if (isBlank(planId)) {
            return WorkflowMcpToolResult.error("INVALID_ARGUMENTS", "plan_id is required");
        }
        try {
            WorkflowTransitionResponse response = planAppService.submitClarification(
                    planId.trim(), lease.userId(), lease.admin(),
                    new WorkflowClarifyRequest(expectedVersion, answers));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("plan", response);
            return WorkflowMcpToolResult.ok(payload);
        } catch (RuntimeException ex) {
            return mapError(ex);
        }
    }

    /**
     * 代用户取消指定非终态并行任务（默认保留 Lane 工作树）。
     *
     * @param lease           已校验租约
     * @param planId          任务 ID
     * @param expectedVersion 可选乐观锁版本
     * @param releaseLane     是否释放 Lane 工作树（默认 {@code false}）
     * @param reason          可选取消原因
     * @return 取消结果
     */
    public WorkflowMcpToolResult cancelWorkflowPlan(WorkflowMcpLease lease,
                                                    String planId,
                                                    Long expectedVersion,
                                                    Boolean releaseLane,
                                                    String reason) {
        if (isBlank(planId)) {
            return WorkflowMcpToolResult.error("INVALID_ARGUMENTS", "plan_id is required");
        }
        try {
            boolean shouldRelease = Boolean.TRUE.equals(releaseLane);
            CancelOutcome outcome = planAppService.cancelPlan(
                    planId.trim(), lease.userId(), lease.admin(),
                    new WorkflowCancelRequest(expectedVersion, shouldRelease, reason));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("accepted", outcome.accepted());
            payload.put("plan", outcome.response());
            return WorkflowMcpToolResult.ok(payload);
        } catch (RuntimeException ex) {
            return mapError(ex);
        }
    }

    private Map<String, Object> buildValidatedDraft(WorkflowMcpLease lease, ProposeWorkflowDraftCommand cmd) {
        if (cmd == null) {
            throw new IllegalArgumentException("draft parameters are required");
        }
        String title = requireBoundedText(cmd.title(), "title", OrchestrationPlan.MAX_TITLE_LENGTH);
        String requirement = requireBoundedText(
                cmd.requirementText(), "requirement_text", OrchestrationPlan.MAX_REQUIREMENT_LENGTH);
        HitlPolicy policy = parseHitlPolicy(cmd.hitlPolicy());
        String workspaceRoot = resolveWorkspaceRoot(lease, cmd.workspaceRoot());
        List<String> services = normalizeServices(cmd.targetServices());
        String rationale = trimToMax(cmd.rationale(), MAX_RATIONALE_LENGTH);

        Map<String, Object> draft = new LinkedHashMap<>();
        draft.put("clientRequestId", "chat-draft-" + UUID.randomUUID());
        draft.put("title", title);
        draft.put("requirementText", requirement);
        draft.put("workspaceRoot", workspaceRoot);
        draft.put("targetServices", services);
        draft.put("hitlPolicy", policy.name());
        draft.put("forceDesign", Boolean.TRUE.equals(cmd.forceDesign()));
        if (!rationale.isEmpty()) {
            draft.put("rationale", rationale);
        }
        return draft;
    }

    private String resolveWorkspaceRoot(WorkflowMcpLease lease, String explicitRoot) {
        if (!isBlank(explicitRoot)) {
            return deps.pathPolicy().requireExistingDirectory(explicitRoot.trim());
        }
        if (!isBlank(lease.workingDir())) {
            return deps.pathPolicy().requireExistingDirectory(lease.workingDir().trim());
        }
        return deps.pathPolicy().defaultWorkspaceRoot()
                .orElseThrow(() -> new IllegalArgumentException(
                        "No valid default workspace root configured; please specify workspace_root"));
    }

    private HitlPolicy parseHitlPolicy(String raw) {
        if (isBlank(raw)) {
            return HitlPolicy.TIERED;
        }
        try {
            return HitlPolicy.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unsupported hitl_policy: " + raw);
        }
    }

    private List<String> normalizeServices(List<String> rawServices) {
        if (rawServices == null || rawServices.isEmpty()) {
            return List.of();
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String item : rawServices) {
            if (!isBlank(item)) {
                unique.add(item.trim());
            }
        }
        return new ArrayList<>(unique);
    }

    private String requireBoundedText(String raw, String field, int maxLength) {
        if (isBlank(raw)) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " exceeds max length " + maxLength);
        }
        return trimmed;
    }

    private String trimToMax(String raw, int maxLength) {
        if (isBlank(raw)) {
            return "";
        }
        String trimmed = raw.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    private int clampLimit(int requested) {
        if (requested <= 0) {
            return DEFAULT_LIST_LIMIT;
        }
        return Math.max(MIN_LIST_LIMIT, Math.min(MAX_LIST_LIMIT, requested));
    }

    private WorkflowMcpToolResult mapError(RuntimeException ex) {
        if (ex instanceof WorkflowFeatureDisabledException) {
            return WorkflowMcpToolResult.error("FEATURE_DISABLED", ex.getMessage());
        }
        if (ex instanceof WorkflowNotFoundException) {
            return WorkflowMcpToolResult.error("NOT_FOUND", ex.getMessage());
        }
        if (ex instanceof WorkflowConflictException) {
            return WorkflowMcpToolResult.error("CONFLICT", ex.getMessage());
        }
        if (ex instanceof IllegalArgumentException) {
            return WorkflowMcpToolResult.error("INVALID_ARGUMENTS", ex.getMessage());
        }
        throw ex;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
