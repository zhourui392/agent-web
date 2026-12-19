package com.example.agentweb.infra.agentrun;

import com.example.agentweb.app.agentrun.port.AgentRuntime;
import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.RuntimeEventSink;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeObservation;
import com.example.agentweb.config.cli.AgentCliProperties;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.infra.cli.AntigravityCliDialect;
import com.example.agentweb.infra.runtime.CliDialectProcessRunner;
import com.example.agentweb.infra.runtime.profile.AgentRuntimeProfile;
import com.example.agentweb.infra.runtime.profile.AgentRuntimeProfileCatalog;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Provider Runtime for Google Antigravity CLI ({@code agy}).
 *
 * <p>委托 {@link CliDialectProcessRunner} 使用未修改的官方 {@code agy} 无头流式 JSON
 * 接口执行；未配置 Profile API Key 时继承 {@code agy} 本机登录态，配置时仅向子进程注入
 * {@code GEMINI_API_KEY} 并通过会话级 {@code --settings} 启用 {@code modelProvider=gemini}。</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
public class AntigravityCliAgentRuntime implements AgentRuntime {

    private final AgentCliProperties cliProperties;
    private final AgentRuntimeProfileCatalog profiles;
    private final AntigravityCliDialect dialect;
    private final CliDialectProcessRunner processRunner;

    /**
     * 构造 Antigravity CLI 运行时适配器。
     *
     * @param cliProperties CLI 配置属性
     * @param profiles 运行时 Profile 目录
     * @param dialect Antigravity CLI 方言
     * @param processRunner 通用方言进程运行器
     */
    @Autowired
    public AntigravityCliAgentRuntime(AgentCliProperties cliProperties,
                                      AgentRuntimeProfileCatalog profiles,
                                      AntigravityCliDialect dialect,
                                      CliDialectProcessRunner processRunner) {
        this.cliProperties = Objects.requireNonNull(cliProperties, "CLI properties");
        this.profiles = profiles;
        this.dialect = Objects.requireNonNull(dialect, "Antigravity dialect");
        this.processRunner = Objects.requireNonNull(processRunner, "process runner");
    }

    @Override
    public Set<AgentType> supportedTypes() {
        return EnumSet.of(AgentType.ANTIGRAVITY);
    }

    @Override
    public RuntimeHandle start(AgentExecutionPlan plan, RuntimeEventSink sink) {
        if (plan.getSubAgentBinding() != null) {
            if (plan.getRuntimeSelection().getProfileId() != null) {
                throw new IllegalStateException("sub-agent Runtime must not use a Runtime Profile");
            }
            if (!plan.getSubAgentBinding().getHooks().isEmpty()) {
                throw new IllegalStateException("Antigravity sub-agent does not support hooks");
            }
            return processRunner.start(plan, sink, dialect, cliProperties.getAntigravity(), null);
        }
        String apiKey = resolveProfileApiKey(plan.getRuntimeSelection().getProfileId());
        return processRunner.start(plan, sink, dialect, cliProperties.getAntigravity(), apiKey);
    }

    @Override
    public void requestStop(RuntimeHandle handle) {
        processRunner.requestStop(handle);
    }

    @Override
    public RuntimeObservation observe(RuntimeHandle handle) {
        return processRunner.observe(handle);
    }

    private String resolveProfileApiKey(String profileId) {
        if (profileId == null || profileId.isBlank()) {
            return null;
        }
        if (profiles == null) {
            throw new IllegalStateException("common CLI Runtime is not configured");
        }
        AgentRuntimeProfile profile = profiles.byId(profileId);
        if (profile == null || profile.getAgentType() != AgentType.ANTIGRAVITY
                || !profile.isEnabled()) {
            throw new IllegalStateException("runtime profile is unavailable: " + profileId);
        }
        return profile.getApiKey();
    }
}
