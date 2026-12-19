package com.example.agentweb.app.subagent;

import com.example.agentweb.domain.subagent.SubAgentCapabilitySelection;
import com.example.agentweb.domain.subagent.SubAgentHookDefinition;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import lombok.Getter;

import java.util.List;

/**
 * 管理员保存子 agent 草稿的应用层输入。
 *
 * @author zhourui
 * @since 2026-11-07
 */
@Getter
public final class SubAgentDraftInput {

    private final String mentionName;
    private final String displayName;
    private final String description;
    private final String endpoint;
    private final String apiKey;
    private final String model;
    private final String reasoningEffort;
    private final Integer contextWindowTokens;
    private final List<SubAgentCapabilitySelection> skills;
    private final List<SubAgentCapabilitySelection> mcpServers;
    private final List<SubAgentHookDefinition> hooks;
    private final String globalPrompt;
    private final SubAgentWorkspaceAccess workspaceAccess;

    private SubAgentDraftInput(Builder builder) {
        this.mentionName = builder.mentionName;
        this.displayName = builder.displayName;
        this.description = builder.description;
        this.endpoint = builder.endpoint;
        this.apiKey = builder.apiKey;
        this.model = builder.model;
        this.reasoningEffort = builder.reasoningEffort;
        this.contextWindowTokens = builder.contextWindowTokens;
        this.skills = builder.skills == null ? List.of() : List.copyOf(builder.skills);
        this.mcpServers = builder.mcpServers == null ? List.of() : List.copyOf(builder.mcpServers);
        this.hooks = builder.hooks == null ? List.of() : List.copyOf(builder.hooks);
        this.globalPrompt = builder.globalPrompt;
        this.workspaceAccess = builder.workspaceAccess == null
                ? SubAgentWorkspaceAccess.INHERIT_YOLO : builder.workspaceAccess;
    }

    /**
     * 创建新的草稿输入构建器。
     *
     * @return 构建器实例
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * {@link SubAgentDraftInput} 构建器。
     *
     * @author zhourui
     * @since 2026-12-19
     */
    public static final class Builder {

        private String mentionName;
        private String displayName;
        private String description = "";
        private String endpoint;
        private String apiKey;
        private String model;
        private String reasoningEffort;
        private Integer contextWindowTokens;
        private List<SubAgentCapabilitySelection> skills = List.of();
        private List<SubAgentCapabilitySelection> mcpServers = List.of();
        private List<SubAgentHookDefinition> hooks = List.of();
        private String globalPrompt = "";
        private SubAgentWorkspaceAccess workspaceAccess = SubAgentWorkspaceAccess.INHERIT_YOLO;

        /**
         * 设置引用标识。
         * @param value 引用标识
         * @return 当前构建器
         */
        public Builder mentionName(String value) {
            this.mentionName = value;
            return this;
        }

        /**
         * 设置展示名称。
         * @param value 展示名称
         * @return 当前构建器
         */
        public Builder displayName(String value) {
            this.displayName = value;
            return this;
        }

        /**
         * 设置角色描述。
         * @param value 角色描述
         * @return 当前构建器
         */
        public Builder description(String value) {
            this.description = value;
            return this;
        }

        /**
         * 设置网关地址。
         * @param value 网关地址
         * @return 当前构建器
         */
        public Builder endpoint(String value) {
            this.endpoint = value;
            return this;
        }

        /**
         * 设置明文 API Key（仅写）。
         * @param value API Key
         * @return 当前构建器
         */
        public Builder apiKey(String value) {
            this.apiKey = value;
            return this;
        }

        /**
         * 设置模型名称。
         * @param value 模型名称
         * @return 当前构建器
         */
        public Builder model(String value) {
            this.model = value;
            return this;
        }

        /**
         * 设置推理等级。
         * @param value 推理等级
         * @return 当前构建器
         */
        public Builder reasoningEffort(String value) {
            this.reasoningEffort = value;
            return this;
        }

        /**
         * 设置上下文窗口。
         * @param value 上下文窗口令牌数
         * @return 当前构建器
         */
        public Builder contextWindowTokens(Integer value) {
            this.contextWindowTokens = value;
            return this;
        }

        /**
         * 设置 Skill 选择列表。
         * @param value Skill 选择列表
         * @return 当前构建器
         */
        public Builder skills(List<SubAgentCapabilitySelection> value) {
            this.skills = value;
            return this;
        }

        /**
         * 设置 MCP Server 选择列表。
         * @param value MCP Server 选择列表
         * @return 当前构建器
         */
        public Builder mcpServers(List<SubAgentCapabilitySelection> value) {
            this.mcpServers = value;
            return this;
        }

        /**
         * 设置 Hook 定义列表。
         * @param value Hook 定义列表
         * @return 当前构建器
         */
        public Builder hooks(List<SubAgentHookDefinition> value) {
            this.hooks = value;
            return this;
        }

        /**
         * 设置全局提示词。
         * @param value 全局提示词
         * @return 当前构建器
         */
        public Builder globalPrompt(String value) {
            this.globalPrompt = value;
            return this;
        }

        /**
         * 设置工作区访问分级。
         * @param value 工作区访问分级
         * @return 当前构建器
         */
        public Builder workspaceAccess(SubAgentWorkspaceAccess value) {
            this.workspaceAccess = value;
            return this;
        }

        /**
         * 构造不可变 {@link SubAgentDraftInput}。
         * @return 草稿输入对象
         */
        public SubAgentDraftInput build() {
            return new SubAgentDraftInput(this);
        }
    }
}
