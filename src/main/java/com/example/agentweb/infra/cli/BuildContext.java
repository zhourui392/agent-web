package com.example.agentweb.infra.cli;

import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.config.cli.AgentCliProperties;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 拼装 CLI 命令所需的上下文。预留 {@code workingDir} / {@code model} 字段以便后续 Codex 实现使用。
 *
 * @author zhourui(V33215020)
 * @since 2026-05-14
 */
public final class BuildContext {

    private final AgentCliProperties.Client config;
    private final String userMessage;
    private final String resumeId;
    private final String workingDir;
    private final String model;
    private final String endpoint;
    private final String reasoningEffort;
    private final boolean explicitApiKey;
    private final boolean sandboxBypassOverride;
    private final boolean workflowMcpEnabled;
    private final List<String> additionalDirs;
    private final SandboxMode sandboxMode;

    private BuildContext(Builder builder) {
        this.config = builder.config;
        this.userMessage = builder.userMessage;
        this.resumeId = builder.resumeId;
        this.workingDir = builder.workingDir;
        this.model = builder.model;
        this.endpoint = builder.endpoint;
        this.reasoningEffort = builder.reasoningEffort;
        this.explicitApiKey = builder.explicitApiKey;
        this.sandboxBypassOverride = builder.sandboxBypassOverride;
        this.workflowMcpEnabled = builder.workflowMcpEnabled;
        this.additionalDirs = builder.additionalDirs == null || builder.additionalDirs.isEmpty()
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<String>(builder.additionalDirs));
        this.sandboxMode = builder.sandboxMode;
    }

    public AgentCliProperties.Client getConfig() {
        return config;
    }

    public String getUserMessage() {
        return userMessage;
    }

    public String getResumeId() {
        return resumeId;
    }

    public String getWorkingDir() {
        return workingDir;
    }

    public String getModel() {
        return model;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public String getReasoningEffort() {
        return reasoningEffort;
    }

    public boolean isExplicitApiKey() {
        return explicitApiKey;
    }

    public boolean isSandboxBypassOverride() {
        return sandboxBypassOverride;
    }

    /**
     * 当前会话是否挂载了内置 {@code agent_workflow} MCP 服务。
     *
     * @return {@code true} 表示已挂载
     */
    public boolean isWorkflowMcpEnabled() {
        return workflowMcpEnabled;
    }

    public List<String> getAdditionalDirs() {
        return additionalDirs;
    }

    public SandboxMode getSandboxMode() {
        return sandboxMode;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * 构造器。仅 {@code config} 与 {@code userMessage} 为必填，其余字段方言按需读取。
     */
    public static final class Builder {
        private AgentCliProperties.Client config;
        private String userMessage;
        private String resumeId;
        private String workingDir;
        private String model;
        private String endpoint;
        private String reasoningEffort;
        private boolean explicitApiKey;
        private boolean sandboxBypassOverride;
        private boolean workflowMcpEnabled;
        private List<String> additionalDirs = Collections.emptyList();
        private SandboxMode sandboxMode;

        public Builder config(AgentCliProperties.Client value) {
            this.config = value;
            return this;
        }

        public Builder userMessage(String value) {
            this.userMessage = value;
            return this;
        }

        public Builder resumeId(String value) {
            this.resumeId = value;
            return this;
        }

        public Builder workingDir(String value) {
            this.workingDir = value;
            return this;
        }

        public Builder model(String value) {
            this.model = value;
            return this;
        }

        public Builder endpoint(String value) {
            this.endpoint = value;
            return this;
        }

        public Builder reasoningEffort(String value) {
            this.reasoningEffort = value;
            return this;
        }

        public Builder explicitApiKey(boolean value) {
            this.explicitApiKey = value;
            return this;
        }

        public Builder sandboxBypassOverride(boolean value) {
            this.sandboxBypassOverride = value;
            return this;
        }

        /**
         * 标记当前执行已注入内置 {@code agent_workflow} MCP 服务。
         *
         * @param value 是否启用
         * @return 当前构建器
         */
        public Builder workflowMcpEnabled(boolean value) {
            this.workflowMcpEnabled = value;
            return this;
        }

        public Builder additionalDirs(List<String> value) {
            this.additionalDirs = value == null ? Collections.emptyList() : value;
            return this;
        }

        public Builder sandboxMode(SandboxMode value) {
            this.sandboxMode = value;
            return this;
        }

        public BuildContext build() {
            return new BuildContext(this);
        }
    }
}
