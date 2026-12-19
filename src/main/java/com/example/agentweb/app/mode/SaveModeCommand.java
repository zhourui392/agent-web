package com.example.agentweb.app.mode;

import java.util.List;
import java.util.Set;

/**
 * 创建 / 编辑模式的入参（能力引用为 Registry 冻结三元组，服务端重验）。
 *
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

    public record CapabilityRefInput(String identifier, String version, String contentHash, int sortOrder) {
    }

    public record McpServerRefInput(String identifier, String version, String contentHash,
                                    String maximumAccess, String transport, int sortOrder) {
    }

    /**
     * 主 Agent 动态编排策略入参。
     *
     * @param enabled 是否启用编排
     * @param roleScopeMode 角色范围模式
     * @param allowedAgentIds 白名单角色 ID 集合
     * @param maxConcurrentDelegations 最大并发委派数
     * @param maxTotalDelegations 最大累计委派数
     * @param maxDelegationTimeoutSeconds 单委派超时时间（秒）
     * @param integrationMode 代码集成策略
     * @author zhourui
     * @since 2026-12-19
     */
    public record OrchestrationPolicyInput(
            boolean enabled,
            String roleScopeMode,
            Set<String> allowedAgentIds,
            Integer maxConcurrentDelegations,
            Integer maxTotalDelegations,
            Integer maxDelegationTimeoutSeconds,
            String integrationMode) {
    }
}
