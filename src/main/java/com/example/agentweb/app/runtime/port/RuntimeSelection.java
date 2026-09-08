package com.example.agentweb.app.runtime.port;

import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.workbench.RuntimeSelectionCanonical;
import lombok.Getter;

import java.util.Objects;

/**
 * 已选 Runtime 和版本约束。
 *
 * <p>profileId、endpoint、model、reasoningEffort 和 runtimeEnvironment 是提交 Run 时
 * 冻结的非秘密绑定；API Key 永远不进入该值对象。</p>
 *
 * @author alex
 * @since 2026-08-01
 */
@Getter
public final class RuntimeSelection {

    private final String profileId;
    private final AgentType agentType;
    private final String endpoint;
    private final String model;
    private final String reasoningEffort;
    private final String runtimeEnvironment;
    private final RuntimeVersionPolicy runtimeVersionPolicy;

    public RuntimeSelection(AgentType agentType,
                            RuntimeVersionPolicy runtimeVersionPolicy) {
        this(null, agentType, null, null, null, null, runtimeVersionPolicy);
    }

    public RuntimeSelection(String profileId, AgentType agentType, String endpoint,
                            String model, String reasoningEffort,
                            String runtimeEnvironment,
                            RuntimeVersionPolicy runtimeVersionPolicy) {
        this.profileId = profileId == null || profileId.trim().isEmpty()
                ? null : profileId.trim();
        this.agentType = Objects.requireNonNull(agentType, "agentType");
        this.endpoint = endpoint == null || endpoint.trim().isEmpty()
                ? null : endpoint.trim();
        this.model = model == null || model.trim().isEmpty() ? null : model.trim();
        this.reasoningEffort = reasoningEffort == null || reasoningEffort.trim().isEmpty()
                ? null : reasoningEffort.trim();
        this.runtimeEnvironment = runtimeEnvironment == null
                || runtimeEnvironment.trim().isEmpty() ? null : runtimeEnvironment.trim();
        this.runtimeVersionPolicy = Objects.requireNonNull(
                runtimeVersionPolicy, "runtimeVersionPolicy");
    }

    /**
     * 仅收紧版本策略为 exact，其他非秘密字段保持不变。
     */
    public RuntimeSelection withExactVersion(String runtimeVersion) {
        return new RuntimeSelection(
                profileId, agentType, endpoint, model, reasoningEffort,
                runtimeEnvironment, RuntimeVersionPolicy.exact(runtimeVersion));
    }

    /**
     * 预检用选择指纹；缺省字段按空串参与规范编码。
     */
    public String selectionFingerprint() {
        return RuntimeSelectionCanonical.fingerprint(
                profileId, agentType.name(), endpoint, model,
                reasoningEffort, runtimeEnvironment);
    }

    /**
     * 最终不可变选择的规范 Hash（含版本策略）。
     */
    public String canonicalSelectionHash() {
        return RuntimeSelectionCanonical.hash(
                profileId, agentType.name(), endpoint, model,
                reasoningEffort, runtimeEnvironment,
                runtimeVersionPolicy.getMode().name(),
                runtimeVersionPolicy.getExactVersion());
    }
}
