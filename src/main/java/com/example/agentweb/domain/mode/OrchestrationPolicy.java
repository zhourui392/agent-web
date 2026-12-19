package com.example.agentweb.domain.mode;

import com.example.agentweb.domain.shared.DomainText;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/**
 * 挂在 {@link ChatMode} 上并随 {@link ModeSnapshot} 冻结的主 Agent 动态编排策略。
 *
 * <p>仅控制主 Agent 通过内置受控工具发起的动态角色委派，不影响用户手动 {@code @} 扇出。</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Getter
@EqualsAndHashCode
@JsonDeserialize(builder = OrchestrationPolicy.Builder.class)
public final class OrchestrationPolicy {

    /** 默认单次父 Run 最大并发委派数。 */
    public static final int DEFAULT_MAX_CONCURRENT_DELEGATIONS = 3;
    /** 允许的最大并发委派数上限。 */
    public static final int MAX_CONCURRENT_LIMIT = 6;
    /** 默认单次父 Run 最大累计委派数。 */
    public static final int DEFAULT_MAX_TOTAL_DELEGATIONS = 12;
    /** 允许的最大累计委派数上限。 */
    public static final int MAX_TOTAL_LIMIT = 30;
    /** 默认单次委派超时时间（秒）。 */
    public static final int DEFAULT_MAX_TIMEOUT_SECONDS = 900;
    /** 最小允许的单次委派超时时间（秒）。 */
    public static final int MIN_TIMEOUT_SECONDS = 30;
    /** 最大允许的单次委派超时时间（秒）。 */
    public static final int MAX_TIMEOUT_SECONDS = 7200;
    /** 白名单角色 ID 数量上限。 */
    public static final int MAX_ALLOWED_AGENT_IDS = 50;
    /** 单个角色 ID 最大长度。 */
    public static final int MAX_AGENT_ID_LENGTH = 160;

    private final boolean enabled;
    private final RoleScopeMode roleScopeMode;
    private final Set<String> allowedAgentIds;
    private final int maxConcurrentDelegations;
    private final int maxTotalDelegations;
    private final int maxDelegationTimeoutSeconds;
    private final IntegrationMode integrationMode;

    private OrchestrationPolicy(Builder builder) {
        this.enabled = builder.enabled;
        this.roleScopeMode = builder.roleScopeMode == null
                ? RoleScopeMode.ALL_GRANTED : builder.roleScopeMode;
        this.allowedAgentIds = normalizeAgentIds(builder.allowedAgentIds);
        this.maxConcurrentDelegations = requireRange(
                builder.maxConcurrentDelegations, 1, MAX_CONCURRENT_LIMIT,
                "maxConcurrentDelegations");
        this.maxTotalDelegations = requireRange(
                builder.maxTotalDelegations, 1, MAX_TOTAL_LIMIT,
                "maxTotalDelegations");
        if (this.maxTotalDelegations < this.maxConcurrentDelegations) {
            throw new IllegalArgumentException(
                    "maxTotalDelegations must be greater than or equal to maxConcurrentDelegations");
        }
        this.maxDelegationTimeoutSeconds = requireRange(
                builder.maxDelegationTimeoutSeconds, MIN_TIMEOUT_SECONDS, MAX_TIMEOUT_SECONDS,
                "maxDelegationTimeoutSeconds");
        this.integrationMode = builder.integrationMode == null
                ? IntegrationMode.AUTO_INTEGRATE_NO_PUSH : builder.integrationMode;
        if (this.enabled && this.roleScopeMode == RoleScopeMode.ALLOW_LIST
                && this.allowedAgentIds.isEmpty()) {
            throw new IllegalArgumentException(
                    "allowedAgentIds must not be empty when roleScopeMode is ALLOW_LIST");
        }
    }

    /**
     * 创建策略构建器。
     *
     * @return 构建器实例
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * 判断指定角色 ID 是否位于当前编排策略允许范围内。
     *
     * @param agentId 目标角色 ID
     * @return 允许调度返回 {@code true}
     */
    public boolean isRoleAllowed(String agentId) {
        if (!enabled || agentId == null || agentId.trim().isEmpty()) {
            return false;
        }
        if (roleScopeMode == RoleScopeMode.ALL_GRANTED) {
            return true;
        }
        return allowedAgentIds.contains(agentId.trim());
    }

    /**
     * 按规范顺序追加策略摘要，供 {@link ModeSnapshot#snapshotHash()} 计算哈希。
     *
     * @param canonical 目标字符串缓冲
     */
    public void appendCanonical(StringBuilder canonical) {
        canonical.append("orchestration@1\n")
                .append(enabled).append('\n')
                .append(roleScopeMode.name()).append('\n')
                .append(maxConcurrentDelegations).append('\n')
                .append(maxTotalDelegations).append('\n')
                .append(maxDelegationTimeoutSeconds).append('\n')
                .append(integrationMode.name()).append('\n');
        for (String id : allowedAgentIds) {
            canonical.append(id).append('\n');
        }
    }

    private static Set<String> normalizeAgentIds(Set<String> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptySet();
        }
        if (source.size() > MAX_ALLOWED_AGENT_IDS) {
            throw new IllegalArgumentException(
                    "allowedAgentIds exceeds max limit: " + MAX_ALLOWED_AGENT_IDS);
        }
        Set<String> sorted = new TreeSet<String>();
        for (String raw : source) {
            sorted.add(DomainText.require(raw, "orchestration allowed agent id", MAX_AGENT_ID_LENGTH));
        }
        return Collections.unmodifiableSet(sorted);
    }

    private static int requireRange(int value, int min, int max, String name) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(
                    name + " must be between " + min + " and " + max + ": " + value);
        }
        return value;
    }

    /**
     * 允许主 Agent 调度的角色范围模式。
     *
     * @author zhourui
     * @since 2026-12-19
     */
    public enum RoleScopeMode {
        ALL_GRANTED,
        ALLOW_LIST
    }

    /**
     * 隔离写角色成果合入主工作分支的策略。
     *
     * @author zhourui
     * @since 2026-12-19
     */
    public enum IntegrationMode {
        AUTO_INTEGRATE_NO_PUSH,
        MANUAL_REVIEW
    }

    /**
     * {@link OrchestrationPolicy} 构建器（同时供 Jackson 反序列化使用）。
     *
     * @author zhourui
     * @since 2026-12-19
     */
    @JsonPOJOBuilder(withPrefix = "")
    public static final class Builder {

        private boolean enabled;
        private RoleScopeMode roleScopeMode = RoleScopeMode.ALL_GRANTED;
        private Set<String> allowedAgentIds = Collections.emptySet();
        private int maxConcurrentDelegations = DEFAULT_MAX_CONCURRENT_DELEGATIONS;
        private int maxTotalDelegations = DEFAULT_MAX_TOTAL_DELEGATIONS;
        private int maxDelegationTimeoutSeconds = DEFAULT_MAX_TIMEOUT_SECONDS;
        private IntegrationMode integrationMode = IntegrationMode.AUTO_INTEGRATE_NO_PUSH;

        /**
         * 设置是否启用主 Agent 编排。
         * @param value 是否启用
         * @return 当前构建器
         */
        public Builder enabled(boolean value) {
            this.enabled = value;
            return this;
        }

        /**
         * 设置角色授权范围模式。
         * @param value 范围模式
         * @return 当前构建器
         */
        public Builder roleScopeMode(RoleScopeMode value) {
            this.roleScopeMode = value;
            return this;
        }

        /**
         * 设置白名单模式下的角色 ID 集合。
         * @param value 角色 ID 集合
         * @return 当前构建器
         */
        public Builder allowedAgentIds(Set<String> value) {
            this.allowedAgentIds = value;
            return this;
        }

        /**
         * 设置单次父 Run 最大并发委派数。
         * @param value 最大并发数
         * @return 当前构建器
         */
        public Builder maxConcurrentDelegations(int value) {
            this.maxConcurrentDelegations = value;
            return this;
        }

        /**
         * 设置单次父 Run 最大累计委派数。
         * @param value 最大累计次数
         * @return 当前构建器
         */
        public Builder maxTotalDelegations(int value) {
            this.maxTotalDelegations = value;
            return this;
        }

        /**
         * 设置单次委派最大超时时间（秒）。
         * @param value 超时秒数
         * @return 当前构建器
         */
        public Builder maxDelegationTimeoutSeconds(int value) {
            this.maxDelegationTimeoutSeconds = value;
            return this;
        }

        /**
         * 设置代码集成合入策略。
         * @param value 集成策略
         * @return 当前构建器
         */
        public Builder integrationMode(IntegrationMode value) {
            this.integrationMode = value;
            return this;
        }

        /**
         * 校验并构造不可变 {@link OrchestrationPolicy}。
         * @return 编排策略对象
         */
        public OrchestrationPolicy build() {
            return new OrchestrationPolicy(this);
        }
    }
}
