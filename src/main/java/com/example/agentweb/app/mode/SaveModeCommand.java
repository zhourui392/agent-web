package com.example.agentweb.app.mode;

import lombok.Builder;

import java.util.List;
import java.util.Set;

/**
 * 创建 / 编辑模式的入参（能力引用为 Registry 冻结三元组，服务端重验）。
 *
 * @param identifier          模式标识符
 * @param displayName         模式展示名
 * @param description         模式描述
 * @param defaultPrompt       默认提示词
 * @param model               覆盖模型
 * @param effort              覆盖推理强度
 * @param commands            绑定命令引用
 * @param skills              绑定技能引用
 * @param mcpServers          绑定 MCP 引用
 * @param orchestrationPolicy 可选的主 Agent 动态编排策略
 * @author alex
 * @since 2026-08-20
 */
public record SaveModeCommand(
        String identifier,
        String displayName,
        String description,
        String defaultPrompt,
        String model,
        String effort,
        List<CapabilityRefInput> commands,
        List<CapabilityRefInput> skills,
        List<McpServerRefInput> mcpServers,
        OrchestrationPolicyInput orchestrationPolicy) {

    /**
     * 绑定命令/技能引用输入。
     *
     * @param identifier  能力标识
     * @param version     能力版本
     * @param contentHash 内容哈希
     * @param sortOrder   排序权重
     */
    public record CapabilityRefInput(String identifier, String version, String contentHash, int sortOrder) {
    }

    /**
     * 绑定 MCP Server 引用输入。
     *
     * @param identifier    服务标识
     * @param version       服务版本
     * @param contentHash   内容哈希
     * @param maximumAccess 最大访问权限
     * @param transport     传输方式
     * @param sortOrder     排序权重
     */
    public record McpServerRefInput(String identifier, String version, String contentHash,
                                    String maximumAccess, String transport, int sortOrder) {
    }

    /**
     * 主 Agent 动态编排策略入参。
     *
     * @param enabled                     是否启用编排
     * @param roleScopeMode               角色范围模式
     * @param allowedAgentIds             白名单角色 ID 集合
     * @param maxConcurrentDelegations    最大并发委派数
     * @param maxTotalDelegations         最大累计委派数
     * @param maxDelegationTimeoutSeconds 单委派超时时间（秒）
     * @param integrationMode             代码集成策略
     * @param planExecutionMode           拆解计划执行门控策略
     * @param autoDispatchReadOnlySteps        是否在步骤就绪时自动派发只读角色任务
     * @param requireVerificationBeforeIntegrate 是否在自动合入前强制要求验证命令通过
     * @param defaultBlueprintId                 可选的默认工作流蓝图 ID
     * @param defaultStepMaxAttempts             可选的默认步骤最大尝试次数
     * @author zhourui
     * @since 2026-12-19
     */
    @Builder
    public record OrchestrationPolicyInput(
            boolean enabled,
            String roleScopeMode,
            Set<String> allowedAgentIds,
            Integer maxConcurrentDelegations,
            Integer maxTotalDelegations,
            Integer maxDelegationTimeoutSeconds,
            String integrationMode,
            String planExecutionMode,
            Boolean autoDispatchReadOnlySteps,
            Boolean requireVerificationBeforeIntegrate,
            String defaultBlueprintId,
            Integer defaultStepMaxAttempts) {
    }
}
