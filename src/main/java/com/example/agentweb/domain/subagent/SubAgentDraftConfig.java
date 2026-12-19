package com.example.agentweb.domain.subagent;

import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.shared.DomainText;
import lombok.Getter;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 子 agent 的非秘密运行配置。API Key 只保存服务端 Secret 引用。
 *
 * @author zhourui
 * @since 2026-11-07
 */
@Getter
public final class SubAgentDraftConfig {

    private static final Pattern MENTION = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final Pattern REASONING = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,63}");
    private static final int MAX_MENTION_LENGTH = 64;
    private static final int MAX_DISPLAY_NAME_LENGTH = 120;
    private static final int MAX_DESCRIPTION_LENGTH = 2000;
    private static final int MAX_ENDPOINT_LENGTH = 2048;
    private static final int MAX_CREDENTIAL_REF_LENGTH = 240;
    private static final int MAX_MODEL_LENGTH = 256;
    private static final int MAX_REASONING_LENGTH = 64;
    private static final int MAX_CONTEXT_WINDOW = 10_000_000;
    private static final int MAX_SKILLS = 100;
    private static final int MAX_MCP_SERVERS = 50;
    private static final int MAX_HOOKS = 50;
    private static final int MAX_GLOBAL_PROMPT_LENGTH = 32 * 1024;

    private final AgentType agentType;
    private final String mentionName;
    private final String displayName;
    private final String description;
    private final String endpoint;
    private final String credentialReference;
    private final String model;
    private final String reasoningEffort;
    private final Integer contextWindowTokens;
    private final List<SubAgentCapabilitySelection> skills;
    private final List<SubAgentCapabilitySelection> mcpServers;
    private final List<SubAgentHookDefinition> hooks;
    private final String globalPrompt;
    private final SubAgentWorkspaceAccess workspaceAccess;

    private SubAgentDraftConfig(Builder builder) {
        this.agentType = requireSupportedAgentType(builder.agentType);
        this.mentionName = requireMention(builder.mentionName);
        this.displayName = DomainText.require(
                builder.displayName, "sub-agent display name", MAX_DISPLAY_NAME_LENGTH);
        this.description = optional(
                builder.description, "sub-agent description", MAX_DESCRIPTION_LENGTH);
        this.endpoint = optionalEndpoint(builder.endpoint);
        this.credentialReference = optionalNullable(
                builder.credentialReference, "sub-agent credential reference",
                MAX_CREDENTIAL_REF_LENGTH);
        this.model = optional(builder.model, "sub-agent model", MAX_MODEL_LENGTH);
        this.reasoningEffort = optionalReasoning(builder.reasoningEffort);
        this.contextWindowTokens = requireContextWindow(builder.contextWindowTokens);
        this.skills = selections(builder.skills, "sub-agent skills", MAX_SKILLS);
        this.mcpServers = selections(
                builder.mcpServers, "sub-agent MCP servers", MAX_MCP_SERVERS);
        this.hooks = hooks(builder.hooks);
        this.globalPrompt = optional(
                builder.globalPrompt, "sub-agent global prompt", MAX_GLOBAL_PROMPT_LENGTH);
        this.workspaceAccess = builder.workspaceAccess == null
                ? SubAgentWorkspaceAccess.INHERIT_YOLO : builder.workspaceAccess;
        if (this.agentType == AgentType.ANTIGRAVITY) {
            if (!this.hooks.isEmpty()) {
                throw new IllegalArgumentException("Antigravity sub-agent does not support hooks");
            }
            if (this.contextWindowTokens != null) {
                throw new IllegalArgumentException(
                        "Antigravity sub-agent does not support context window override");
            }
        }
    }

    /**
     * 创建新的配置构建器。
     *
     * @return 构建器实例
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * 基于当前配置创建预填的构建器副本。
     *
     * @return 预填构建器
     */
    public Builder toBuilder() {
        return builder()
                .agentType(agentType)
                .mentionName(mentionName)
                .displayName(displayName)
                .description(description)
                .endpoint(endpoint)
                .credentialReference(credentialReference)
                .model(model)
                .reasoningEffort(reasoningEffort)
                .contextWindowTokens(contextWindowTokens)
                .skills(skills)
                .mcpServers(mcpServers)
                .hooks(hooks)
                .globalPrompt(globalPrompt)
                .workspaceAccess(workspaceAccess);
    }

    /**
     * 返回替换凭据引用后的配置副本，保留现有工作区访问分级。
     *
     * @param reference 新的服务端 Secret 引用
     * @return 更新后的配置副本
     */
    public SubAgentDraftConfig withCredentialReference(String reference) {
        return toBuilder().credentialReference(reference).build();
    }

    /**
     * 返回替换工作区访问分级后的配置副本。
     *
     * @param next 新的工作区访问分级；{@code null} 回退为 {@link SubAgentWorkspaceAccess#INHERIT_YOLO}
     * @return 更新后的配置副本
     */
    public SubAgentDraftConfig withWorkspaceAccess(SubAgentWorkspaceAccess next) {
        return toBuilder().workspaceAccess(next).build();
    }

    /**
     * 返回替换运行时类型后的配置副本。
     *
     * @param next 目标运行时类型；{@code null} 回退为 {@link AgentType#CODEX}
     * @return 更新后的配置副本
     */
    public SubAgentDraftConfig withAgentType(AgentType next) {
        return toBuilder().agentType(next).build();
    }

    /**
     * 判断当前配置是否已绑定服务端凭据引用。
     *
     * @return 已配置返回 {@code true}
     */
    public boolean hasCredentialReference() {
        return credentialReference != null && !credentialReference.isEmpty();
    }

    /**
     * 计算排除明文与凭据引用的规范配置 SHA-256 哈希。
     *
     * <p>为保持存量哈希兼容，{@link SubAgentWorkspaceAccess#INHERIT_YOLO} 不追加额外字段。</p>
     *
     * @return 64 位小写十六进制 SHA-256
     */
    public String configurationHash() {
        StringBuilder canonical = new StringBuilder();
        CanonicalHashing.appendFramed(canonical, "schema", "sub-agent-config@1");
        CanonicalHashing.appendFramed(canonical, "mentionName", mentionName);
        CanonicalHashing.appendFramed(canonical, "displayName", displayName);
        CanonicalHashing.appendFramed(canonical, "description", description);
        CanonicalHashing.appendFramed(canonical, "endpoint", endpoint);
        CanonicalHashing.appendFramed(canonical, "credentialConfigured",
                hasCredentialReference());
        CanonicalHashing.appendFramed(canonical, "model", model);
        CanonicalHashing.appendFramed(canonical, "reasoningEffort", reasoningEffort);
        CanonicalHashing.appendFramed(canonical, "contextWindowTokens", contextWindowTokens);
        appendSelections(canonical, "skill", skills);
        appendSelections(canonical, "mcp", mcpServers);
        for (SubAgentHookDefinition hook : hooks) {
            CanonicalHashing.appendFramed(canonical, "hookIdentifier", hook.getIdentifier());
            CanonicalHashing.appendFramed(canonical, "hookHash", hook.getPackageHash());
        }
        CanonicalHashing.appendFramed(canonical, "globalPrompt", globalPrompt);
        if (workspaceAccess != SubAgentWorkspaceAccess.INHERIT_YOLO) {
            CanonicalHashing.appendFramed(canonical, "workspaceAccess", workspaceAccess.name());
        }
        if (agentType != AgentType.CODEX) {
            CanonicalHashing.appendFramed(canonical, "agentType", agentType.name());
        }
        return CanonicalHashing.sha256(canonical.toString());
    }

    private static void appendSelections(StringBuilder canonical, String kind,
                                         List<SubAgentCapabilitySelection> values) {
        for (SubAgentCapabilitySelection value : values) {
            CanonicalHashing.appendFramed(canonical, kind + "Identifier", value.getIdentifier());
            CanonicalHashing.appendFramed(canonical, kind + "Version", value.getVersion());
            CanonicalHashing.appendFramed(canonical, kind + "Required", value.isRequired());
            CanonicalHashing.appendFramed(canonical, kind + "ArtifactHash",
                    value.getArtifactHash());
        }
    }

    private static AgentType requireSupportedAgentType(AgentType value) {
        if (value == null) {
            return AgentType.CODEX;
        }
        if (value != AgentType.CODEX && value != AgentType.ANTIGRAVITY) {
            throw new IllegalArgumentException("sub-agent supports CODEX and ANTIGRAVITY only");
        }
        return value;
    }

    private static String requireMention(String value) {
        String normalized = DomainText.require(
                value, "sub-agent mention name", MAX_MENTION_LENGTH);
        if (!MENTION.matcher(normalized).matches()) {
            throw new IllegalArgumentException(
                    "sub-agent mention name must use lowercase letters, digits or hyphen");
        }
        return normalized;
    }

    private static String optionalReasoning(String value) {
        if (value == null || value.trim().isEmpty()) {
            return "";
        }
        String normalized = DomainText.require(
                value, "sub-agent reasoning effort", MAX_REASONING_LENGTH);
        if (!REASONING.matcher(normalized).matches()) {
            throw new IllegalArgumentException("sub-agent reasoning effort is invalid");
        }
        return normalized;
    }

    private static String optionalEndpoint(String value) {
        if (value == null || value.trim().isEmpty()) {
            return "";
        }
        String normalized = DomainText.require(
                value, "sub-agent endpoint", MAX_ENDPOINT_LENGTH);
        try {
            URI endpoint = URI.create(normalized);
            if (!endpoint.isAbsolute() || endpoint.getHost() == null
                    || endpoint.getHost().isBlank()
                    || endpoint.getUserInfo() != null
                    || !"https".equalsIgnoreCase(endpoint.getScheme())
                    && !"http".equalsIgnoreCase(endpoint.getScheme())) {
                throw new IllegalArgumentException("sub-agent endpoint must use http or https");
            }
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("sub-agent endpoint is invalid", failure);
        }
        return normalized;
    }

    private static Integer requireContextWindow(Integer value) {
        if (value == null) {
            return null;
        }
        if (value < 1 || value > MAX_CONTEXT_WINDOW) {
            throw new IllegalArgumentException("sub-agent context window is out of range");
        }
        return value;
    }

    private static List<SubAgentCapabilitySelection> selections(
            List<SubAgentCapabilitySelection> source, String name, int maximum) {
        if (source == null || source.size() > maximum) {
            throw new IllegalArgumentException(name + " exceed the allowed limit");
        }
        List<SubAgentCapabilitySelection> result = new ArrayList<SubAgentCapabilitySelection>(source);
        Set<String> identifiers = new HashSet<String>();
        for (SubAgentCapabilitySelection value : result) {
            if (value == null) {
                throw new IllegalArgumentException(name + " exceed the allowed limit");
            }
            if (!identifiers.add(value.getIdentifier())) {
                throw new IllegalArgumentException(name + " must not contain duplicate identifiers");
            }
        }
        return Collections.unmodifiableList(result);
    }

    private static List<SubAgentHookDefinition> hooks(List<SubAgentHookDefinition> source) {
        if (source == null || source.size() > MAX_HOOKS) {
            throw new IllegalArgumentException("sub-agent hooks exceed the allowed limit");
        }
        List<SubAgentHookDefinition> result = new ArrayList<SubAgentHookDefinition>(source);
        Set<String> identifiers = new HashSet<String>();
        for (SubAgentHookDefinition value : result) {
            if (value == null) {
                throw new IllegalArgumentException("sub-agent hooks exceed the allowed limit");
            }
            if (!identifiers.add(value.getIdentifier())) {
                throw new IllegalArgumentException("sub-agent hook identifiers must be unique");
            }
        }
        return Collections.unmodifiableList(result);
    }

    private static String optional(String value, String name, int maximum) {
        if (value == null || value.trim().isEmpty()) {
            return "";
        }
        return DomainText.require(value, name, maximum);
    }

    private static String optionalNullable(String value, String name, int maximum) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return DomainText.require(value, name, maximum);
    }

    /**
     * {@link SubAgentDraftConfig} 构建器。
     *
     * @author zhourui
     * @since 2026-12-19
     */
    public static final class Builder {

        private AgentType agentType = AgentType.CODEX;
        private String mentionName;
        private String displayName;
        private String description = "";
        private String endpoint;
        private String credentialReference;
        private String model;
        private String reasoningEffort;
        private Integer contextWindowTokens;
        private List<SubAgentCapabilitySelection> skills = List.of();
        private List<SubAgentCapabilitySelection> mcpServers = List.of();
        private List<SubAgentHookDefinition> hooks = List.of();
        private String globalPrompt = "";
        private SubAgentWorkspaceAccess workspaceAccess = SubAgentWorkspaceAccess.INHERIT_YOLO;

        /**
         * 设置运行时类型（默认 {@link AgentType#CODEX}）。
         * @param value 运行时类型
         * @return 当前构建器
         */
        public Builder agentType(AgentType value) {
            this.agentType = value;
            return this;
        }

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
         * 设置服务端凭据引用。
         * @param value 凭据引用
         * @return 当前构建器
         */
        public Builder credentialReference(String value) {
            this.credentialReference = value;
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
         * 设置上下文窗口上限。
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
         * 校验并构造不可变 {@link SubAgentDraftConfig}。
         * @return 配置对象
         */
        public SubAgentDraftConfig build() {
            return new SubAgentDraftConfig(this);
        }
    }
}
