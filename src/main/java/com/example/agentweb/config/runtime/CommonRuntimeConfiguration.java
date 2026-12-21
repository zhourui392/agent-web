package com.example.agentweb.config.runtime;

import com.example.agentweb.app.agentrun.port.AgentRuntime;
import com.example.agentweb.app.chatrun.ChatRunExecutor;
import com.example.agentweb.app.chatrun.ChatRunLauncher;
import com.example.agentweb.app.chatrun.ChatRunLifecycleService;
import com.example.agentweb.app.chatrun.ChatRunPromptBuilder;
import com.example.agentweb.app.chatrun.ChatRunQueryService;
import com.example.agentweb.app.chatrun.ChatRunRuntimeLauncher;
import com.example.agentweb.app.chatrun.ChatRunRuntimeTerminationReconciler;
import com.example.agentweb.app.chatrun.RunOriginRoutingChatRunLauncher;
import com.example.agentweb.app.orchestration.OrchestrationCapacityGuard;
import com.example.agentweb.app.runtime.ChatExecutionPlanProvider;
import com.example.agentweb.app.runtime.ExecutionPlanProvider;
import com.example.agentweb.app.runtime.ExecutionPlanProviderRegistry;
import com.example.agentweb.app.runtime.port.AgentExecutionGateway;
import com.example.agentweb.app.runtime.port.ChatRunRuntimeHandleStore;
import com.example.agentweb.app.runtime.port.ChatRunRuntimeSelectionStore;
import com.example.agentweb.app.runtime.port.RuntimeLimits;
import com.example.agentweb.app.runtime.port.RuntimePreflightGateway;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.domain.capability.McpServerCatalog;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.capability.SkillCatalog;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.infra.agentrun.RoutingAgentGateway;
import com.example.agentweb.infra.runtime.AgentProcessKernel;
import com.example.agentweb.infra.runtime.CodexRuntimeCompatibilityMatrix;
import com.example.agentweb.infra.runtime.CodexRuntimePreflightGateway;
import com.example.agentweb.infra.runtime.FileRuntimeSecretStore;
import com.example.agentweb.infra.runtime.RuntimeCapabilityMaterializer;
import com.example.agentweb.infra.runtime.RuntimeCleanup;
import com.example.agentweb.infra.runtime.RuntimeCommandFactory;
import com.example.agentweb.infra.runtime.RuntimeEventDecoder;
import com.example.agentweb.infra.runtime.RuntimeOutputRedactor;
import com.example.agentweb.infra.runtime.RuntimeProcessRegistry;
import com.example.agentweb.infra.runtime.RuntimeSecretResolver;
import com.example.agentweb.infra.runtime.RuntimeWorkspaceMaterializer;
import com.example.agentweb.infra.runtime.SqliteChatRunRuntimeSelectionStore;
import com.example.agentweb.infra.runtime.profile.AgentRuntimeProfileCatalog;
import com.example.agentweb.infra.runtime.profile.AgentRuntimeProfileFileLoader;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Paths;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 公共 Runtime 基础设施、Provider Registry 与 Chat launcher 切换的生产装配。
 *
 * <p>底层 Gateway/Preflight 无条件注册，保证 recovery 与 Workbench preflight 在开关关闭时
 * 仍具备 fail-closed 技术观察；来源路由保证普通 Chat 与 Workbench 不互相旁路。</p>
 *
 * @author alex
 * @since 2026-08-01
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CommonRuntimeProperties.class)
public class CommonRuntimeConfiguration {

    @Bean
    public RuntimeCommandFactory commonRuntimeCommandFactory(
            CommonRuntimeProperties properties) {
        return new RuntimeCommandFactory(
                properties.getCodexCommand(), properties.isSandboxBypass());
    }

    @Bean
    public AgentRuntimeProfileCatalog commonRuntimeProfileCatalog(
            CommonRuntimeProperties properties) {
        return AgentRuntimeProfileFileLoader.load(Paths.get(properties.getProfileFile()));
    }

    @Bean
    @ConditionalOnMissingBean(ChatRunRuntimeSelectionStore.class)
    public ChatRunRuntimeSelectionStore commonRuntimeSelectionStore(
            JdbcTemplate jdbcTemplate) {
        return new SqliteChatRunRuntimeSelectionStore(jdbcTemplate);
    }

    @Bean
    public RuntimeWorkspaceMaterializer commonRuntimeWorkspaceMaterializer(
            CommonRuntimeProperties properties) {
        return new RuntimeWorkspaceMaterializer(
                Paths.get(properties.getTempRoot()),
                properties.isRepositoryRuntimeConfigurationAllowed());
    }

    @Bean
    public FileRuntimeSecretStore commonRuntimeSecretResolver(
            Environment environment, CommonRuntimeProperties properties) {
        return new FileRuntimeSecretStore(
                environment, Paths.get(properties.getSubAgentSecretFile()));
    }

    @Bean
    public RuntimeCapabilityMaterializer commonRuntimeCapabilityMaterializer(
            SkillCatalog skillCatalog,
            McpServerCatalog mcpServerCatalog,
            RuntimeSecretResolver secretResolver,
            com.example.agentweb.domain.capability.CapabilityArtifactRegistry
                    artifactRegistry) {
        return new RuntimeCapabilityMaterializer(
                skillCatalog, mcpServerCatalog, secretResolver, artifactRegistry);
    }

    @Bean
    public RuntimeOutputRedactor commonRuntimeOutputRedactor() {
        return new RuntimeOutputRedactor();
    }

    @Bean
    public RuntimeEventDecoder commonRuntimeEventDecoder(
            RuntimeOutputRedactor outputRedactor) {
        return new RuntimeEventDecoder(
                outputRedactor,
                com.example.agentweb.domain.runtime.RuntimeCommandPolicy.classify(),
                new com.example.agentweb.infra.cli.CodexEventNormalizer());
    }

    @Bean
    public RuntimeProcessRegistry commonRuntimeProcessRegistry() {
        return new RuntimeProcessRegistry();
    }

    @Bean
    public RuntimeCleanup commonRuntimeCleanup() {
        return new RuntimeCleanup();
    }

    @Bean(name = "commonRuntimeMonitorExecutor", destroyMethod = "shutdownNow")
    public ExecutorService commonRuntimeMonitorExecutor() {
        return Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("common-runtime-monitor-", 1).factory());
    }

    @Bean
    public OrchestrationCapacityGuard orchestrationCapacityGuard(
            CommonRuntimeProperties properties) {
        return new OrchestrationCapacityGuard(properties.getMaxConcurrentSubProcesses());
    }

    @Bean(destroyMethod = "close")
    public AgentProcessKernel commonRuntimeProcessKernel(
            RuntimeCommandFactory commandFactory,
            RuntimeWorkspaceMaterializer workspaceMaterializer,
            RuntimeCapabilityMaterializer capabilityMaterializer,
            RuntimeEventDecoder eventDecoder,
            RuntimeProcessRegistry processRegistry,
            RuntimeCleanup cleanup,
            @Qualifier("commonRuntimeMonitorExecutor")
                    Executor monitorExecutor) {
        return new AgentProcessKernel(
                commandFactory, workspaceMaterializer,
                capabilityMaterializer, eventDecoder,
                processRegistry, cleanup, monitorExecutor);
    }

    @Bean
    @Primary
    public RoutingAgentGateway commonRuntimeExecutionGateway(
            List<AgentRuntime> runtimes) {
        return new RoutingAgentGateway(runtimes);
    }

    @Bean
    public CodexRuntimeCompatibilityMatrix commonRuntimeCompatibilityMatrix(
            CommonRuntimeProperties properties) {
        return new CodexRuntimeCompatibilityMatrix(
                properties.getCompatibilityMatrixVersion(),
                new java.util.LinkedHashSet<SandboxMode>(
                        Arrays.asList(
                                SandboxMode.READ_ONLY,
                                SandboxMode.WORKSPACE_WRITE)),
                true);
    }

    @Bean
    public RuntimePreflightGateway commonRuntimePreflightGateway(
            CommonRuntimeProperties properties,
            CodexRuntimeCompatibilityMatrix compatibilityMatrix) {
        return new CodexRuntimePreflightGateway(
                properties.getCodexCommand(),
                compatibilityMatrix,
                Duration.ofSeconds(
                        properties.getVersionProbeTimeoutSeconds()),
                properties.getVersionProbeMaxBytes());
    }

    @Bean
    public ChatExecutionPlanProvider chatExecutionPlanProvider(
            ChatRunQueryService queryService,
            ChatRunPromptBuilder promptBuilder,
            CommonRuntimeProperties properties,
            AgentRuntimeProfileCatalog profileCatalog,
            ChatRunRuntimeSelectionStore selectionStore,
            com.example.agentweb.domain.mode.ChatModeCapabilityResolver modeCapabilityResolver,
            com.example.agentweb.app.mode.HandoffFilePort handoffFilePort,
            org.springframework.beans.factory.ObjectProvider<
                    com.example.agentweb.app.runtime.port.WorkflowChatMcpPort> workflowChatMcpPort) {
        ResolvedCapabilityBinding binding =
                ResolvedCapabilityBinding.resolve(
                        "common-runtime-policy@1", "chat-default", "1",
                        CanonicalHashing.sha256("chat-default@1"),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        properties.getCompatibilityMatrixVersion());
        RuntimeLimits limits = new RuntimeLimits(
                Duration.ofSeconds(properties.getChatTimeoutSeconds()),
                properties.getChatMaxOutputBytes());
        ChatExecutionPlanProvider provider = new ChatExecutionPlanProvider(
                queryService, promptBuilder, binding, limits, profileCatalog, selectionStore,
                modeCapabilityResolver, handoffFilePort,
                properties.getCompatibilityMatrixVersion());
        provider.setWorkflowChatMcpPort(workflowChatMcpPort.getIfAvailable());
        return provider;
    }

    @Bean
    public com.example.agentweb.domain.mode.ChatModeCapabilityResolver chatModeCapabilityResolver(
            com.example.agentweb.domain.capability.CapabilityArtifactRegistry artifactRegistry) {
        return new com.example.agentweb.domain.mode.ChatModeCapabilityResolver(
                artifactRegistry);
    }

    @Bean
    public ExecutionPlanProviderRegistry executionPlanProviderRegistry(
            List<ExecutionPlanProvider> providers) {
        return new ExecutionPlanProviderRegistry(providers);
    }

    @Bean
    public ChatRunRuntimeLauncher commonRuntimeChatRunLauncher(
            ChatRunRepository runRepository,
            ExecutionPlanProviderRegistry registry,
            AgentExecutionGateway executionGateway,
            ChatRunRuntimeHandleStore handleStore,
            ChatRunLifecycleService lifecycleService,
            ChatRunRuntimeTerminationReconciler terminationReconciler,
            Clock clock,
            @Qualifier("agentExecutor") Executor executor,
            org.springframework.beans.factory.ObjectProvider<
                    com.example.agentweb.app.runtime.port.WorkflowChatMcpPort> workflowChatMcpPort) {
        ChatRunRuntimeLauncher launcher = new ChatRunRuntimeLauncher(
                runRepository, registry, executionGateway, handleStore,
                lifecycleService, terminationReconciler, clock, executor);
        launcher.setWorkflowChatMcpPort(workflowChatMcpPort.getIfAvailable());
        return launcher;
    }

    @Bean
    @Primary
    public ChatRunLauncher runOriginRoutingChatRunLauncher(
            ChatRunRepository runRepository,
            ChatRunExecutor legacyLauncher,
            ChatRunRuntimeLauncher commonRuntimeLauncher,
            CommonRuntimeProperties properties,
            ListableBeanFactory beanFactory) {
        ChatRunLauncher chatLauncher = properties.isChatEnabled()
                ? commonRuntimeLauncher : legacyLauncher;
        ChatRunLauncher routing = new RunOriginRoutingChatRunLauncher(
                runRepository, chatLauncher);
        com.example.agentweb.domain.subagent.SubAgentRepository subAgentRepository =
                beanFactory.getBeanProvider(com.example.agentweb.domain.subagent.SubAgentRepository.class)
                        .getIfAvailable();
        com.example.agentweb.domain.subagent.SubAgentInvocationRepository invocationRepository =
                beanFactory.getBeanProvider(
                                com.example.agentweb.domain.subagent.SubAgentInvocationRepository.class)
                        .getIfAvailable();
        com.example.agentweb.app.subagent.SubAgentExecutionPlanFactory planFactory =
                beanFactory.getBeanProvider(
                                com.example.agentweb.app.subagent.SubAgentExecutionPlanFactory.class)
                        .getIfAvailable();
        com.example.agentweb.app.subagent.SubAgentBatchRunCoordinator batchCoordinator =
                beanFactory.getBeanProvider(
                                com.example.agentweb.app.subagent.SubAgentBatchRunCoordinator.class)
                        .getIfAvailable();
        if (subAgentRepository == null || invocationRepository == null
                || planFactory == null || batchCoordinator == null) {
            return routing;
        }
        ExecutionPlanProviderRegistry registry = beanFactory.getBean(ExecutionPlanProviderRegistry.class);
        AgentExecutionGateway executionGateway = beanFactory.getBean(AgentExecutionGateway.class);
        Executor executor = beanFactory.getBean("agentExecutor", Executor.class);
        return new com.example.agentweb.app.subagent.SubAgentAwareChatRunLauncher(
                routing, runRepository, subAgentRepository, invocationRepository,
                registry, planFactory, batchCoordinator, executionGateway, executor);
    }
}
