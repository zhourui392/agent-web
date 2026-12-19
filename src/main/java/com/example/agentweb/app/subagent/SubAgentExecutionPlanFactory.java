package com.example.agentweb.app.subagent;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.ExecutionIdentity;
import com.example.agentweb.app.runtime.port.RuntimeSelection;
import com.example.agentweb.app.runtime.port.SubAgentBinding;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentInvocation;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 从父执行计划和冻结子 agent 快照构造独立执行计划。
 *
 * @author zhourui
 * @since 2026-11-07
 */
@Component
public class SubAgentExecutionPlanFactory {

    private final SubAgentSnapshotCodec snapshotCodec;
    private final SubAgentCapabilityBindingResolver capabilityResolver;

    /**
     * 构造子 agent 执行计划工厂。
     *
     * @param snapshotCodec 快照编解码器
     * @param capabilityResolver 能力绑定解析器
     */
    public SubAgentExecutionPlanFactory(
            SubAgentSnapshotCodec snapshotCodec,
            SubAgentCapabilityBindingResolver capabilityResolver) {
        this.snapshotCodec = snapshotCodec;
        this.capabilityResolver = capabilityResolver;
    }

    /**
     * 基于父执行计划与冻结的子 agent 调用快照创建子执行计划。
     *
     * @param parent 父会话执行计划
     * @param invocation 冻结的子 agent 调用
     * @return 子 agent 执行计划
     */
    public AgentExecutionPlan create(AgentExecutionPlan parent,
                                     SubAgentInvocation invocation) {
        Objects.requireNonNull(parent, "parent execution plan");
        Objects.requireNonNull(invocation, "sub-agent invocation");
        AgentType parentType = parent.getRuntimeSelection().getAgentType();
        if (parentType != AgentType.CODEX && parentType != AgentType.ANTIGRAVITY) {
            throw new IllegalStateException(
                    "sub-agent execution currently supports Codex and Antigravity sessions only");
        }
        SubAgentSnapshotCodec.ExecutionSnapshot snapshot =
                snapshotCodec.readSnapshot(invocation.getSnapshotJson());
        if (!snapshot.agentId().equals(invocation.getAgentId())
                || snapshot.revision() != invocation.getRevision()) {
            throw new IllegalStateException("sub-agent execution snapshot identity drifted");
        }
        SubAgentDraftConfig config = snapshot.configuration();
        ResolvedCapabilityBinding capabilities = capabilityResolver.resolve(
                snapshot.agentId(), snapshot.revision(), config.configurationHash(),
                config, parent.getCapabilityBinding(), parent.getRequiredSkillIds(),
                parent.getRequiredMcpServerIds());
        RuntimeSelection selection = new RuntimeSelection(
                null, AgentType.CODEX, config.getEndpoint(), config.getModel(),
                config.getReasoningEffort(), null,
                parent.getRuntimeSelection().getRuntimeVersionPolicy());
        ExecutionIdentity identity = new ExecutionIdentity(
                invocation.getId(), parent.getExecutionIdentity().getOwnerId(),
                parent.getExecutionIdentity().getOriginReference() + "#" + snapshot.agentId(),
                parent.getExecutionIdentity().getConversationId(),
                parent.getExecutionIdentity().getUserMessageId());
        SubAgentBinding binding = new SubAgentBinding(
                snapshot.agentId(), snapshot.revision(), config.configurationHash(),
                config.getCredentialReference(), config.getContextWindowTokens(),
                config.getGlobalPrompt(), config.getHooks());
        return new AgentExecutionPlan(
                identity, selection, parent.getPromptPayload(),
                parent.getWorkspaceLayout(), capabilities, parent.getRuntimeLimits(),
                null, binding);
    }
}
