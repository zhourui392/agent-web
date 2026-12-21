package com.example.agentweb.app.mode;

import com.example.agentweb.domain.mode.ChatMode;
import com.example.agentweb.domain.mode.ModeCapabilities;
import com.example.agentweb.domain.mode.OrchestrationPolicy;

import java.util.List;
import java.util.Set;

/**
 * 模式对外只读视图（我的模式 / 编辑回填）。
 *
 * @param orchestrationPolicy 可选的主 Agent 动态编排策略视图
 * @author alex
 * @since 2026-08-20
 */
public record ModeView(
        String id,
        String identifier,
        String displayName,
        String description,
        String defaultPrompt,
        String model,
        String effort,
        Long sourceRevisionId,
        List<CommandRefView> commands,
        List<SkillRefView> skills,
        List<McpServerRefView> mcpServers,
        OrchestrationPolicyView orchestrationPolicy) {

    public record CommandRefView(String identifier, String version, String contentHash) {
    }

    public record SkillRefView(String identifier, String version, String contentHash) {
    }

    public record McpServerRefView(String identifier, String version, String contentHash,
                                   String maximumAccess, String transport) {
    }

    /**
     * 主 Agent 动态编排策略只读视图。
     *
     * @param enabled 是否启用编排
     * @param roleScopeMode 角色范围模式
     * @param allowedAgentIds 白名单角色 ID 集合
     * @param maxConcurrentDelegations 最大并发委派数
     * @param maxTotalDelegations 最大累计委派数
     * @param maxDelegationTimeoutSeconds 单委派超时时间（秒）
     * @param integrationMode 代码集成策略
     * @param planExecutionMode 拆解计划执行门控策略
     * @param autoDispatchReadOnlySteps 是否在步骤就绪时自动派发只读角色任务
     * @param requireVerificationBeforeIntegrate 是否在自动合入前强制要求验证命令通过
     * @param defaultBlueprintId 可选的默认工作流蓝图 ID
     * @param defaultStepMaxAttempts 默认步骤最大尝试次数
     * @author zhourui
     * @since 2026-12-19
     */
    public record OrchestrationPolicyView(
            boolean enabled,
            String roleScopeMode,
            Set<String> allowedAgentIds,
            int maxConcurrentDelegations,
            int maxTotalDelegations,
            int maxDelegationTimeoutSeconds,
            String integrationMode,
            String planExecutionMode,
            boolean autoDispatchReadOnlySteps,
            boolean requireVerificationBeforeIntegrate,
            String defaultBlueprintId,
            int defaultStepMaxAttempts) {

        /**
         * 由领域值对象转换为只读视图。
         *
         * @param policy 编排策略值对象
         * @return 只读视图；入参为 {@code null} 时返回 {@code null}
         */
        public static OrchestrationPolicyView from(OrchestrationPolicy policy) {
            if (policy == null) {
                return null;
            }
            return new OrchestrationPolicyView(
                    policy.isEnabled(),
                    policy.getRoleScopeMode().name(),
                    policy.getAllowedAgentIds(),
                    policy.getMaxConcurrentDelegations(),
                    policy.getMaxTotalDelegations(),
                    policy.getMaxDelegationTimeoutSeconds(),
                    policy.getIntegrationMode().name(),
                    policy.getPlanExecutionMode().name(),
                    policy.isAutoDispatchReadOnlySteps(),
                    policy.isRequireVerificationBeforeIntegrate(),
                    policy.getDefaultBlueprintId(),
                    policy.getDefaultStepMaxAttempts());
        }
    }

    public static ModeView from(ChatMode mode) {
        ModeCapabilities capabilities = mode.getCapabilities();
        return new ModeView(
                mode.getId(), mode.getIdentifier(), mode.getDisplayName(),
                mode.getDescription(), mode.getDefaultPrompt(),
                mode.getModel(), mode.getEffort(), mode.getSourceRevisionId(),
                capabilities.getCommands().stream()
                        .map(r -> new CommandRefView(r.getIdentifier(), r.getVersion(), r.getContentHash()))
                        .toList(),
                capabilities.getSkills().stream()
                        .map(r -> new SkillRefView(r.getIdentifier(), r.getVersion(), r.getContentHash()))
                        .toList(),
                capabilities.getMcpServers().stream()
                        .map(r -> new McpServerRefView(r.getIdentifier(), r.getVersion(),
                                r.getContentHash(), r.getMaximumAccess(), r.getTransport()))
                        .toList(),
                OrchestrationPolicyView.from(mode.getOrchestrationPolicy()));
    }
}
