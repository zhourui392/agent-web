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
    private final Set<String> requiredSkillIds;
    private final Set<String> requiredMcpServerIds;
    private final OrchestrationMcpBinding orchestrationMcpBinding;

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
        this.requiredSkillIds = immutableIdentifiers(requiredSkillIds, "required Skill ids");
        this.requiredMcpServerIds = immutableIdentifiers(
                requiredMcpServerIds, "required MCP Server ids");
        this.orchestrationMcpBinding = null;
    }

    private AgentExecutionPlan(AgentExecutionPlan source,
                               OrchestrationMcpBinding orchestrationMcpBinding) {
        if (source.subAgentBinding != null && orchestrationMcpBinding != null) {
            throw new IllegalStateException(
                    "sub-agent execution plan must not carry orchestration MCP binding");
        }
        this.executionIdentity = source.executionIdentity;
        this.runtimeSelection = source.runtimeSelection;
        this.promptPayload = source.promptPayload;
        this.workspaceLayout = source.workspaceLayout;
        this.capabilityBinding = source.capabilityBinding;
        this.runtimeLimits = source.runtimeLimits;
        this.resumeId = source.resumeId;
        this.subAgentBinding = source.subAgentBinding;
        this.requiredSkillIds = source.requiredSkillIds;
        this.requiredMcpServerIds = source.requiredMcpServerIds;
        this.orchestrationMcpBinding = orchestrationMcpBinding;
    }

    /**
     * Returns a copy of this execution plan with the built-in orchestration MCP binding attached.
     * Sub-agent plans ({@code subAgentBinding != null}) are rejected to prevent recursive spawning.
     *
     * @param binding orchestration MCP binding, may be {@code null}
     * @return copy with binding attached
     * @throws IllegalStateException if attached to a sub-agent execution plan
     */
    public AgentExecutionPlan withOrchestrationMcpBinding(OrchestrationMcpBinding binding) {
        return new AgentExecutionPlan(this, binding);
    }

    private static Set<String> immutableIdentifiers(Set<String> values, String name) {
        if (values == null || values.contains(null) || values.contains("")) {
            throw new IllegalArgumentException(name + " must be complete");
        }
        return Collections.unmodifiableSet(new HashSet<String>(values));
    }
}
