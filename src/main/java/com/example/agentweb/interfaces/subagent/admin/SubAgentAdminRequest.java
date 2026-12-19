package com.example.agentweb.interfaces.subagent.admin;

import com.example.agentweb.app.subagent.SubAgentDraftInput;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentCapabilitySelection;
import com.example.agentweb.domain.subagent.SubAgentHookDefinition;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * 子 agent 草稿保存请求。直接复用本机 Codex CLI，模型与思考等级可选。
 *
 * @author zhourui
 * @since 2026-11-07
 */
@Getter
@Setter
public class SubAgentAdminRequest {

    private static final int DEFAULT_HOOK_TIMEOUT_SECONDS = 30;

    @Size(max = 32)
    private String agentType;

    @NotBlank
    @Size(max = 64)
    private String mentionName;

    @NotBlank
    @Size(max = 120)
    private String displayName;

    @Size(max = 2000)
    private String description;

    @Size(max = 256)
    private String model;

    @Size(max = 64)
    private String reasoningEffort;

    private Integer contextWindowTokens;

    @Size(max = 32)
    private String workspaceAccess;

    @Valid
    private List<CapabilityRequest> skills = new ArrayList<CapabilityRequest>();

    @Valid
    private List<CapabilityRequest> mcpServers = new ArrayList<CapabilityRequest>();

    @Valid
    private List<HookRequest> hooks = new ArrayList<HookRequest>();

    @Size(max = 32768)
    private String globalPrompt;

    /**
     * 转换为应用层草稿输入对象。
     *
     * @return 草稿输入
     */
    public SubAgentDraftInput toInput() {
        return SubAgentDraftInput.builder()
                .agentType(agentType == null || agentType.trim().isEmpty()
                        ? AgentType.CODEX : AgentType.parseKnown(agentType))
                .mentionName(mentionName)
                .displayName(displayName)
                .description(description)
                .model(model)
                .reasoningEffort(reasoningEffort)
                .contextWindowTokens(contextWindowTokens)
                .skills(capabilities(skills))
                .mcpServers(capabilities(mcpServers))
                .hooks(hooks())
                .globalPrompt(globalPrompt)
                .workspaceAccess(SubAgentWorkspaceAccess.fromStringOrDefault(workspaceAccess))
                .build();
    }

    private List<SubAgentCapabilitySelection> capabilities(List<CapabilityRequest> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream().map(value -> new SubAgentCapabilitySelection(
                value.getIdentifier(), value.getVersion(), value.isRequired())).toList();
    }

    private List<SubAgentHookDefinition> hooks() {
        if (hooks == null) {
            return List.of();
        }
        return hooks.stream().map(value -> new SubAgentHookDefinition(
                value.getIdentifier(), value.getEvent(), value.getMatcher(),
                value.getTimeoutSeconds(), value.getScript())).toList();
    }

    /**
     * 能力引用请求项。
     *
     * @author zhourui
     * @since 2026-11-07
     */
    @Getter
    @Setter
    public static class CapabilityRequest {
        @NotBlank
        @Size(max = 160)
        private String identifier;
        @NotBlank
        @Size(max = 80)
        private String version;
        private boolean required;
    }

    /**
     * Hook 配置请求项。
     *
     * @author zhourui
     * @since 2026-11-07
     */
    @Getter
    @Setter
    public static class HookRequest {
        @NotBlank
        @Size(max = 120)
        private String identifier;
        @NotBlank
        @Size(max = 80)
        private String event;
        @Size(max = 256)
        private String matcher;
        private int timeoutSeconds = DEFAULT_HOOK_TIMEOUT_SECONDS;
        @NotBlank
        @Size(max = 131072)
        private String script;
    }
}
