package com.example.agentweb.app.runtime.port;

import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import lombok.Getter;

import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 一次公共 Agent Runtime 执行所需的完整、不可变事实。
 *
 * <p>应用层负责完成业务校验并组装本对象；Runtime 只执行该计划，
 * 不从缺省值推断来源流程、写权限或能力选择。</p>
 *
 * @author alex
 * @since 2026-08-01
 */
@Getter
public final class AgentExecutionPlan {

    private final ExecutionIdentity executionIdentity;
    private final RuntimeSelection runtimeSelection;
    private final PromptPayload promptPayload;
    private final WorkspaceLayout workspaceLayout;
    private final ResolvedCapabilityBinding capabilityBinding;
    private final RuntimeLimits runtimeLimits;
    private final String resumeId;
    private final SubAgentBinding subAgentBinding;
    private final WorkflowMcpBinding workflowMcpBinding;
    private final Set<String> requiredSkillIds;
    private final Set<String> requiredMcpServerIds;

    public AgentExecutionPlan(ExecutionIdentity executionIdentity,
                              RuntimeSelection runtimeSelection,
                              PromptPayload promptPayload,
                              WorkspaceLayout workspaceLayout,
                              ResolvedCapabilityBinding capabilityBinding,
                              RuntimeLimits runtimeLimits) {
        this(executionIdentity, runtimeSelection, promptPayload,
                workspaceLayout, capabilityBinding, runtimeLimits, null);
    }

    public AgentExecutionPlan(
            ExecutionIdentity executionIdentity,
            RuntimeSelection runtimeSelection,
            PromptPayload promptPayload,
            WorkspaceLayout workspaceLayout,
            ResolvedCapabilityBinding capabilityBinding,
            RuntimeLimits runtimeLimits,
            String resumeId) {
        this(executionIdentity, runtimeSelection, promptPayload, workspaceLayout,
                capabilityBinding, runtimeLimits, resumeId, null);
    }

    public AgentExecutionPlan(
            ExecutionIdentity executionIdentity,
            RuntimeSelection runtimeSelection,
            PromptPayload promptPayload,
            WorkspaceLayout workspaceLayout,
            ResolvedCapabilityBinding capabilityBinding,
            RuntimeLimits runtimeLimits,
            String resumeId,
            SubAgentBinding subAgentBinding) {
        this(executionIdentity, runtimeSelection, promptPayload, workspaceLayout,
                capabilityBinding, runtimeLimits, resumeId,
                subAgentBinding, Collections.<String>emptySet(),
                Collections.<String>emptySet());
    }

    public AgentExecutionPlan(
            ExecutionIdentity executionIdentity,
            RuntimeSelection runtimeSelection,
            PromptPayload promptPayload,
            WorkspaceLayout workspaceLayout,
            ResolvedCapabilityBinding capabilityBinding,
            RuntimeLimits runtimeLimits,
            String resumeId,
            SubAgentBinding subAgentBinding,
            Set<String> requiredSkillIds,
            Set<String> requiredMcpServerIds) {
        this(executionIdentity, runtimeSelection, promptPayload, workspaceLayout,
                capabilityBinding, runtimeLimits, resumeId, subAgentBinding, null,
                requiredSkillIds, requiredMcpServerIds);
    }

    /**
     * 完整构造器（含可选并行任务 MCP 绑定）。
     *
     * @param executionIdentity    执行身份
     * @param runtimeSelection     运行时选择
     * @param promptPayload        提示词载荷
     * @param workspaceLayout      工作区布局
     * @param capabilityBinding    能力绑定
     * @param runtimeLimits        运行限制
     * @param resumeId             续聊 ID
     * @param subAgentBinding      子 agent 绑定（非空时禁止挂载对话级 MCP）
     * @param workflowMcpBinding   并行任务 MCP 绑定
     * @param requiredSkillIds     必选 Skill ID
     * @param requiredMcpServerIds 必选 MCP Server ID
     */
    public AgentExecutionPlan(
            ExecutionIdentity executionIdentity,
            RuntimeSelection runtimeSelection,
            PromptPayload promptPayload,
            WorkspaceLayout workspaceLayout,
            ResolvedCapabilityBinding capabilityBinding,
            RuntimeLimits runtimeLimits,
            String resumeId,
            SubAgentBinding subAgentBinding,
            WorkflowMcpBinding workflowMcpBinding,
            Set<String> requiredSkillIds,
            Set<String> requiredMcpServerIds) {
        this.executionIdentity = Objects.requireNonNull(
                executionIdentity, "executionIdentity");
        this.runtimeSelection = Objects.requireNonNull(runtimeSelection, "runtimeSelection");
        this.promptPayload = Objects.requireNonNull(promptPayload, "promptPayload");
        this.workspaceLayout = Objects.requireNonNull(workspaceLayout, "workspaceLayout");
        this.capabilityBinding = Objects.requireNonNull(
                capabilityBinding, "capabilityBinding");
        this.runtimeLimits = Objects.requireNonNull(runtimeLimits, "runtimeLimits");
        this.resumeId = resumeId == null || resumeId.trim().isEmpty()
                ? null : resumeId.trim();
        this.subAgentBinding = subAgentBinding;
        this.workflowMcpBinding = workflowMcpBinding;
        this.requiredSkillIds = immutableIdentifiers(requiredSkillIds, "required Skill ids");
        this.requiredMcpServerIds = immutableIdentifiers(
                requiredMcpServerIds, "required MCP Server ids");
    }

    /**
     * 返回附加指定并行任务 MCP 绑定的新计划副本。
     *
     * @param binding 并行任务 MCP 绑定
     * @return 新的不可变执行计划
     */
    public AgentExecutionPlan withWorkflowMcpBinding(WorkflowMcpBinding binding) {
        return new AgentExecutionPlan(
                executionIdentity, runtimeSelection, promptPayload, workspaceLayout,
                capabilityBinding, runtimeLimits, resumeId, subAgentBinding, binding,
                requiredSkillIds, requiredMcpServerIds);
    }

    private static Set<String> immutableIdentifiers(Set<String> values, String name) {
        if (values == null || values.contains(null) || values.contains("")) {
            throw new IllegalArgumentException(name + " must be complete");
        }
        return Collections.unmodifiableSet(new HashSet<String>(values));
    }
}
