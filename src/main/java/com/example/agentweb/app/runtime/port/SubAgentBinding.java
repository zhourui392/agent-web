package com.example.agentweb.app.runtime.port;

import com.example.agentweb.domain.shared.DomainText;
import com.example.agentweb.domain.subagent.SubAgentHookDefinition;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 子 agent 路径的执行级绑定；为空时 Runtime 保持普通 Profile 行为。
 *
 * @author zhourui
 * @since 2026-11-07
 */
@Getter
@EqualsAndHashCode
public final class SubAgentBinding {

    private static final int MAX_ID_LENGTH = 160;
    private static final int MAX_CREDENTIAL_REF_LENGTH = 240;
    private static final int MAX_INSTRUCTIONS_LENGTH = 32 * 1024;

    private final String agentId;
    private final int revision;
    private final String configurationHash;
    private final String credentialReference;
    private final Integer contextWindowTokens;
    private final String developerInstructions;
    private final List<SubAgentHookDefinition> hooks;
    private final SubAgentWorkspaceAccess workspaceAccess;

    private SubAgentBinding(Builder builder) {
        this.agentId = DomainText.require(
                builder.agentId, "sub-agent binding id", MAX_ID_LENGTH);
        if (builder.revision < 1) {
            throw new IllegalArgumentException("sub-agent binding revision must be positive");
        }
        this.revision = builder.revision;
        this.configurationHash = requireConfigurationHash(builder.configurationHash);
        this.credentialReference = optionalCredentialReference(builder.credentialReference);
        if (builder.contextWindowTokens != null && builder.contextWindowTokens < 1) {
            throw new IllegalArgumentException("sub-agent binding context window must be positive");
        }
        this.contextWindowTokens = builder.contextWindowTokens;
        this.developerInstructions = normalizeInstructions(builder.developerInstructions);
        this.hooks = validateHooks(builder.hooks);
        this.workspaceAccess = builder.workspaceAccess == null
                ? SubAgentWorkspaceAccess.INHERIT_YOLO : builder.workspaceAccess;
    }

    private static String requireConfigurationHash(String value) {
        String hash = DomainText.requireSha256(value, "sub-agent binding configuration hash");
        if (!Objects.equals(hash, hash.trim())) {
            throw new IllegalArgumentException("sub-agent binding hash is invalid");
        }
        return hash;
    }

    private static String optionalCredentialReference(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return DomainText.require(
                value, "sub-agent binding credential reference", MAX_CREDENTIAL_REF_LENGTH);
    }

    private static String normalizeInstructions(String value) {
        String instructions = value == null ? "" : value.trim();
        if (instructions.length() > MAX_INSTRUCTIONS_LENGTH) {
            throw new IllegalArgumentException("sub-agent developer instructions exceed the limit");
        }
        return instructions;
    }

    private static List<SubAgentHookDefinition> validateHooks(List<SubAgentHookDefinition> source) {
        if (source == null) {
            throw new IllegalArgumentException("sub-agent binding hooks must be complete");
        }
        for (SubAgentHookDefinition hook : source) {
            if (hook == null) {
                throw new IllegalArgumentException("sub-agent binding hooks must be complete");
            }
        }
        return Collections.unmodifiableList(new ArrayList<SubAgentHookDefinition>(source));
    }

    /**
     * 创建新的执行绑定构建器。
     *
     * @return 构建器实例
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * {@link SubAgentBinding} 构建器。
     *
     * @author zhourui
     * @since 2026-12-19
     */
    public static final class Builder {

        private String agentId;
        private int revision;
        private String configurationHash;
        private String credentialReference;
        private Integer contextWindowTokens;
        private String developerInstructions = "";
        private List<SubAgentHookDefinition> hooks = List.of();
        private SubAgentWorkspaceAccess workspaceAccess = SubAgentWorkspaceAccess.INHERIT_YOLO;

        /**
         * 设置角色 ID。
         * @param value 角色 ID
         * @return 当前构建器
         */
        public Builder agentId(String value) {
            this.agentId = value;
            return this;
        }

        /**
         * 设置角色发布版本号。
         * @param value 发布版本号
         * @return 当前构建器
         */
        public Builder revision(int value) {
            this.revision = value;
            return this;
        }

        /**
         * 设置规范配置哈希。
         * @param value 配置 SHA-256 哈希
         * @return 当前构建器
         */
        public Builder configurationHash(String value) {
            this.configurationHash = value;
            return this;
        }

        /**
         * 设置凭据引用。
         * @param value 服务端凭据引用
         * @return 当前构建器
         */
        public Builder credentialReference(String value) {
            this.credentialReference = value;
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
         * 设置开发者角色指令。
         * @param value 开发者角色指令
         * @return 当前构建器
         */
        public Builder developerInstructions(String value) {
            this.developerInstructions = value;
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
         * 设置工作区访问分级。
         * @param value 工作区访问分级
         * @return 当前构建器
         */
        public Builder workspaceAccess(SubAgentWorkspaceAccess value) {
            this.workspaceAccess = value;
            return this;
        }

        /**
         * 校验并构造不可变 {@link SubAgentBinding}。
         * @return 执行绑定对象
         */
        public SubAgentBinding build() {
            return new SubAgentBinding(this);
        }
    }
}
