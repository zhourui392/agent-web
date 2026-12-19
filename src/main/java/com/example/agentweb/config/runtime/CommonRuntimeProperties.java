package com.example.agentweb.config.runtime;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Chat/Workbench 公共进程 Runtime 的 feature flag、安全边界和受管技术参数。
 *
 * <p>Profile endpoint/model/Key 由 data/secrets.properties 的独立索引管理；未配置 Key
 * 的 CLI Profile 继续继承本机 CLI 登录态。</p>
 *
 * @author alex
 * @since 2026-08-01
 */
@ConfigurationProperties(prefix = "agent.runtime")
@Getter
@Setter
public class CommonRuntimeProperties {

    private boolean chatEnabled;
    private String codexCommand = "codex";
    private boolean sandboxBypass = false;
    private boolean repositoryRuntimeConfigurationAllowed = false;
    private String tempRoot = "data/runtime";
    private String compatibilityMatrixVersion = "m0-2026-07-22";
    private long versionProbeTimeoutSeconds = 5L;
    private long versionProbeMaxBytes = 4096L;
    private long chatTimeoutSeconds = 7200L;
    private long chatMaxOutputBytes = 8L * 1024L * 1024L;
    private String profileFile = "data/secrets.properties";
    private String subAgentSecretFile = "data/secrets.properties";
    private int maxConcurrentSubProcesses = 8;
    private String orchestrationMcpApprovalMode = "approve";

    @PostConstruct
    public void validate() {
        if (hasBlankRequiredPath() || hasInvalidLimits()) {
            throw new IllegalStateException(
                    "Invalid common Runtime configuration");
        }
    }

    private boolean hasBlankRequiredPath() {
        return isBlank(codexCommand)
                || isBlank(tempRoot)
                || isBlank(profileFile)
                || isBlank(subAgentSecretFile)
                || isBlank(compatibilityMatrixVersion);
    }

    private boolean hasInvalidLimits() {
        return versionProbeTimeoutSeconds < 1L
                || versionProbeMaxBytes < 1L
                || chatTimeoutSeconds < 1L
                || chatMaxOutputBytes < 1L
                || maxConcurrentSubProcesses < 1;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
