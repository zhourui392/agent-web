package com.example.agentweb.app.runtime;

import com.example.agentweb.app.chatrun.ChatRunExecutionContext;
import com.example.agentweb.app.chatrun.ChatRunPromptBuilder;
import com.example.agentweb.app.chatrun.ChatRunQueryService;
import com.example.agentweb.app.chatrun.PreparedChatRunPrompt;
import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.AgentRuntimeSurface;
import com.example.agentweb.app.agentrun.port.AgentHistoryMessage;
import com.example.agentweb.app.runtime.port.ChatRunRuntimeSelectionStore;
import com.example.agentweb.app.runtime.port.ExecutionIdentity;
import com.example.agentweb.app.runtime.port.HistoryDelivery;
import com.example.agentweb.app.runtime.port.PromptPayload;
import com.example.agentweb.app.runtime.port.RuntimeLimits;
import com.example.agentweb.app.runtime.port.RuntimeSelection;
import com.example.agentweb.app.runtime.port.RuntimeProfileSelector;
import com.example.agentweb.app.runtime.port.RuntimeVersionPolicy;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.RunOrigin;
import com.example.agentweb.domain.mode.ModeSnapshot;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.runtime.RunMode;

import java.util.Collections;
import java.util.Objects;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 从普通 Chat 的持久化执行投影组装公共 Runtime 执行计划。
 *
 * <p>当前公共进程 Runtime 只支持 Codex、Prompt 前缀历史且尚未承载 recall/resume；
 * 对这些不能无损迁移的输入统一 fail-closed。</p>
 *
 * @author alex
 * @since 2026-08-01
 */
public final class ChatExecutionPlanProvider implements ExecutionPlanProvider {

    private final ChatRunQueryService queryService;
    private final ChatRunPromptBuilder promptBuilder;
    private final ResolvedCapabilityBinding capabilityBinding;
    private final RuntimeLimits runtimeLimits;
    private final RuntimeProfileSelector profileSelector;
    private final ChatRunRuntimeSelectionStore selectionStore;
    private final com.example.agentweb.domain.mode.ChatModeCapabilityResolver modeCapabilityResolver;
    private final com.example.agentweb.app.mode.HandoffFilePort handoffFilePort;
    private final String runtimeCompatibility;
    private com.example.agentweb.app.runtime.port.MasterOrchestrationMcpPort masterOrchestrationMcpPort;

    public ChatExecutionPlanProvider(
            ChatRunQueryService queryService,
            ChatRunPromptBuilder promptBuilder,
            ResolvedCapabilityBinding capabilityBinding,
            RuntimeLimits runtimeLimits) {
        this(queryService, promptBuilder, capabilityBinding, runtimeLimits, null);
    }

    public ChatExecutionPlanProvider(
            ChatRunQueryService queryService,
            ChatRunPromptBuilder promptBuilder,
            ResolvedCapabilityBinding capabilityBinding,
            RuntimeLimits runtimeLimits,
            RuntimeProfileSelector profileSelector) {
        this(queryService, promptBuilder, capabilityBinding, runtimeLimits,
                profileSelector, null);
    }

    public ChatExecutionPlanProvider(
            ChatRunQueryService queryService,
            ChatRunPromptBuilder promptBuilder,
            ResolvedCapabilityBinding capabilityBinding,
            RuntimeLimits runtimeLimits,
            RuntimeProfileSelector profileSelector,
            ChatRunRuntimeSelectionStore selectionStore) {
        this(queryService, promptBuilder, capabilityBinding, runtimeLimits,
                profileSelector, selectionStore, null, null, null);
    }

    public ChatExecutionPlanProvider(
            ChatRunQueryService queryService,
            ChatRunPromptBuilder promptBuilder,
            ResolvedCapabilityBinding capabilityBinding,
            RuntimeLimits runtimeLimits,
            RuntimeProfileSelector profileSelector,
            ChatRunRuntimeSelectionStore selectionStore,
            com.example.agentweb.domain.mode.ChatModeCapabilityResolver modeCapabilityResolver,
            com.example.agentweb.app.mode.HandoffFilePort handoffFilePort,
            String runtimeCompatibility) {
        this.queryService = Objects.requireNonNull(queryService, "queryService");
        this.promptBuilder = Objects.requireNonNull(promptBuilder, "promptBuilder");
        this.capabilityBinding = Objects.requireNonNull(
                capabilityBinding, "capabilityBinding");
        this.runtimeLimits = Objects.requireNonNull(runtimeLimits, "runtimeLimits");
        this.profileSelector = profileSelector;
        this.selectionStore = selectionStore;
        this.modeCapabilityResolver = modeCapabilityResolver;
        this.handoffFilePort = handoffFilePort;
        this.runtimeCompatibility = runtimeCompatibility;
    }

    /**
     * Optional port issuing ephemeral MCP leases for master-agent orchestration runs.
     *
     * @param port master orchestration MCP port, may be {@code null}
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setMasterOrchestrationMcpPort(
            com.example.agentweb.app.runtime.port.MasterOrchestrationMcpPort port) {
        this.masterOrchestrationMcpPort = port;
    }

    @Override
    public boolean supports(RunOrigin origin) {
        return origin == RunOrigin.CHAT;
    }

    @Override
    public AgentExecutionPlan prepare(ChatRun run) {
        ChatRun requiredRun = Objects.requireNonNull(run, "run");
        requiredRun.requireOrdinaryChat();
        ChatRunExecutionContext context = queryService.findExecutionContext(
                        requiredRun.getId().getValue())
                .orElseThrow(() -> new IllegalStateException(
                        "persisted Chat execution context is unavailable"));
        requiredRun.requireExactOrdinaryExecutionContext(
                context.getRunId(), context.getSessionId(),
                context.getUserMessageId(), context.isRecallEnabled());
        requireSupportedContext(requiredRun, context);

        ModeSnapshot modeSnapshot = context.getModeSnapshot();
        ResolvedCapabilityBinding binding = this.capabilityBinding;
        com.example.agentweb.app.chatrun.ChatRunPromptExtras extras =
                com.example.agentweb.app.chatrun.ChatRunPromptExtras.none();
        if (modeSnapshot != null) {
            if (modeCapabilityResolver == null || runtimeCompatibility == null) {
                throw new IllegalStateException(
                        "chat mode runtime delivery is not configured");
            }
            com.example.agentweb.domain.mode.ResolvedModeCapabilities resolved =
                    modeCapabilityResolver.resolve(
                            modeSnapshot, context.getAgentType(), runtimeCompatibility);
            binding = resolved.getBinding();
            extras = new com.example.agentweb.app.chatrun.ChatRunPromptExtras(
                    context.getHandoffFilePath(),
                    readHandoffContent(context),
                    capabilityAnnouncement(modeSnapshot));
        }

        AgentExecutionPlan plan = new AgentExecutionPlan(
                new ExecutionIdentity(
                        requiredRun.getId().getValue(), context.getUserId(),
                        "chat:" + requiredRun.getSessionId(), context.getSessionId(),
                        context.getUserMessageId()),
                applyModeOverrides(runtimeSelection(requiredRun, context), modeSnapshot),
                preparePayload(context, extras), workspaceLayout(context.getWorkingDir()),
                binding, runtimeLimits, context.getResumeId());
        return attachOrchestrationMcpIfEnabled(requiredRun, context, modeSnapshot, plan);
    }

    private AgentExecutionPlan attachOrchestrationMcpIfEnabled(
            ChatRun run,
            ChatRunExecutionContext context,
            ModeSnapshot modeSnapshot,
            AgentExecutionPlan plan) {
        if (modeSnapshot == null
                || modeSnapshot.getOrchestrationPolicy() == null
                || !modeSnapshot.getOrchestrationPolicy().isEnabled()) {
            return plan;
        }
        if (context.getAgentType() != AgentType.CODEX) {
            throw new IllegalStateException("Orchestration mode currently supports Codex only");
        }
        if (masterOrchestrationMcpPort == null) {
            return plan;
        }
        com.example.agentweb.app.runtime.port.MasterOrchestrationMcpPort.MasterOrchestrationContext mcpCtx =
                com.example.agentweb.app.runtime.port.MasterOrchestrationMcpPort.MasterOrchestrationContext
                        .builder()
                        .parentRunId(run.getId().getValue())
                        .userId(context.getUserId())
                        .sessionId(context.getSessionId())
                        .workingDir(context.getWorkingDir())
                        .policy(modeSnapshot.getOrchestrationPolicy())
                        .basePlan(plan)
                        .build();
        return masterOrchestrationMcpPort.bindForMasterRun(mcpCtx)
                .map(plan::withOrchestrationMcpBinding)
                .orElse(plan);
    }

    private RuntimeSelection applyModeOverrides(RuntimeSelection selection, ModeSnapshot modeSnapshot) {
        if (modeSnapshot == null) {
            return selection;
        }
        return new RuntimeSelection(selection.getProfileId(), selection.getAgentType(),
                selection.getEndpoint(),
                modeSnapshot.getModel() != null ? modeSnapshot.getModel() : selection.getModel(),
                modeSnapshot.getEffort() != null ? modeSnapshot.getEffort() : selection.getReasoningEffort(),
                selection.getRuntimeEnvironment(), selection.getRuntimeVersionPolicy());
    }

    private PromptPayload preparePayload(
            ChatRunExecutionContext context, com.example.agentweb.app.chatrun.ChatRunPromptExtras extras) {
        PreparedChatRunPrompt prepared = Objects.requireNonNull(
                extras.isEmpty()
                        ? promptBuilder.prepareDetailed(context, context.getMessage())
                        : promptBuilder.prepareDetailed(context, context.getMessage(),
                        com.example.agentweb.app.agentrun.port.HistoryDeliveryMode.PROMPT_PREFIX,
                        extras),
                "prepared Chat Runtime prompt");
        if (context.getAgentType() == AgentType.NATIVE) {
            return new PromptPayload(context.getMessage(), CanonicalHashing.sha256(context.getMessage()),
                    HistoryDelivery.TYPED, context.getHistory().stream().map(message -> new AgentHistoryMessage(
                            message.getRole(), message.getContent())).collect(Collectors.toList()));
        }
        String prompt = prepared.getPrompt();
        return new PromptPayload(prompt, CanonicalHashing.sha256(prompt), HistoryDelivery.PROMPT_PREFIX);
    }

    private WorkspaceLayout workspaceLayout(String root) {
        return new WorkspaceLayout(root, Collections.singletonList(root),
                Collections.singletonList(root), SandboxMode.WORKSPACE_WRITE);
    }

    private String readHandoffContent(ChatRunExecutionContext context) {
        if (handoffFilePort == null || context.getHandoffFilePath() == null) {
            return null;
        }
        return handoffFilePort.readContent(
                context.getWorkingDir(), context.getHandoffFilePath());
    }

    /** SELECTED_CAPABILITIES part：列出已绑定的运行时能力。 */
    private String capabilityAnnouncement(
            ModeSnapshot snapshot) {
        StringBuilder announcement = new StringBuilder();
        announcement.append("当前会话绑定了模式「")
                .append(snapshot.getDisplayName()).append("」。\n");
        if (!snapshot.getSkills().isEmpty()) {
            announcement.append("可用 Skills: ");
            announcement.append(snapshot.getSkills().stream()
                    .map(com.example.agentweb.domain.mode.ModeCapabilities.SkillRef::getIdentifier)
                    .collect(Collectors.joining(", "))).append('\n');
        }
        if (!snapshot.getMcpServers().isEmpty()) {
            announcement.append("可用 MCP Servers: ").append(snapshot.getMcpServers().stream()
                    .map(com.example.agentweb.domain.mode.ModeCapabilities.McpServerRef::getIdentifier)
                    .collect(Collectors.joining(", "))).append('\n');
        }
        appendOrchestrationAnnouncement(announcement, snapshot);
        return announcement.toString();
    }

    private void appendOrchestrationAnnouncement(StringBuilder target, ModeSnapshot snapshot) {
        com.example.agentweb.domain.mode.OrchestrationPolicy policy =
                snapshot.getOrchestrationPolicy();
        if (policy == null || !policy.isEnabled()) {
            return;
        }
        target.append("多 Agent 编排已开启，你作为主 Agent 可通过 MCP server `agent_orchestrator` ")
                .append("调用工具：list_role_agents、spawn_role_agent、wait_delegations、")
                .append("get_delegation_detail、stop_delegation、integrate_delegation、")
                .append("cleanup_delegation_worktree。\n")
                .append("并发上限: ").append(policy.getMaxConcurrentDelegations())
                .append("，累计上限: ").append(policy.getMaxTotalDelegations())
                .append("，集成策略: ").append(policy.getIntegrationMode().name()).append("。\n");
    }

    private void requireSupportedContext(
            ChatRun run, ChatRunExecutionContext context) {
        com.example.agentweb.domain.agentrun.AgentOfferPolicy.requireSurfaceEligible(
                context.getAgentType(), com.example.agentweb.domain.agentrun.AgentSurface.CHAT);
        boolean profilesConfigured = profilesConfigured(context.getAgentType());
        if (!profilesConfigured
                && context.getAgentType() != AgentType.CODEX
                && context.getAgentType() != AgentType.ANTIGRAVITY) {
            throw new IllegalStateException(
                    "common Chat Runtime currently supports Codex and Antigravity CLI without a profile");
        }
        if (!profilesConfigured && run.isRecallEnabled()) {
            throw new IllegalStateException(
                    "common Chat Runtime does not yet support recall");
        }
        if (!profilesConfigured && context.getResumeId() != null
                && !context.getResumeId().trim().isEmpty()) {
            throw new IllegalStateException(
                    "common Chat Runtime does not yet support provider resume");
        }
    }

    private RuntimeSelection runtimeSelection(ChatRun run,
                                              ChatRunExecutionContext context) {
        if (selectionStore != null) {
            java.util.Optional<RuntimeSelection> persisted = selectionStore.find(run.getId());
            if (persisted.isPresent()) {
                return persisted.get();
            }
        }
        if (!profilesConfigured(context.getAgentType())) {
            return new RuntimeSelection(context.getAgentType(), RuntimeVersionPolicy.configured());
        }
        RuntimeSelection selected = profileSelector.selection(context.getAgentType(),
                AgentRuntimeSurface.CHAT, RunMode.DISCUSS_READ_ONLY, null, null, null);
        if (selected.getRuntimeEnvironment() != null || context.getEnv() == null
                || context.getEnv().isBlank()) {
            return selected;
        }
        return new RuntimeSelection(selected.getProfileId(), selected.getAgentType(),
                selected.getEndpoint(), selected.getModel(), selected.getReasoningEffort(),
                context.getEnv(), selected.getRuntimeVersionPolicy());
    }

    private boolean profilesConfigured(AgentType agentType) {
        return profileSelector != null && profileSelector.hasProfiles(agentType);
    }
}
