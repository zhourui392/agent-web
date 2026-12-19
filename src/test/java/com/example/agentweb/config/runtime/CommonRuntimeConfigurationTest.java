package com.example.agentweb.config.runtime;

import com.example.agentweb.app.agentrun.port.AgentGateway;
import com.example.agentweb.app.chatrun.ChatRunEventBufferFactory;
import com.example.agentweb.app.chatrun.ChatRunExecutor;
import com.example.agentweb.app.chatrun.ChatRunLauncher;
import com.example.agentweb.app.chatrun.ChatRunLifecycleService;
import com.example.agentweb.app.chatrun.ChatRunPromptBuilder;
import com.example.agentweb.app.chatrun.ChatRunQueryService;
import com.example.agentweb.app.chatrun.ChatRunRecoveryService;
import com.example.agentweb.app.chatrun.ChatRunRuntimeLauncher;
import com.example.agentweb.app.chatrun.ChatToolInvocationTrackerFactory;
import com.example.agentweb.app.chatrun.DefaultChatRunRuntimeTerminationReconciler;
import com.example.agentweb.app.chatrun.RunOriginRoutingChatRunLauncher;
import com.example.agentweb.app.runtime.ExecutionPlanProvider;
import com.example.agentweb.app.runtime.ExecutionPlanProviderRegistry;
import com.example.agentweb.config.ModeConfiguration;
import com.example.agentweb.config.capability.CapabilityCatalogProperties;
import com.example.agentweb.domain.capability.CapabilityArtifactRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.agentweb.app.runtime.port.AgentExecutionGateway;
import com.example.agentweb.app.runtime.port.RuntimePreflightGateway;
import com.example.agentweb.app.subagent.SubAgentSecretWriter;
import com.example.agentweb.domain.capability.McpServerCatalog;
import com.example.agentweb.domain.capability.SkillCatalog;
import com.example.agentweb.domain.chat.SessionRepository;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.chatrun.RunOrigin;
import com.example.agentweb.infra.chatrun.SqliteChatRunRuntimeOutputQuery;
import com.example.agentweb.infra.agentrun.RoutingAgentGateway;
import com.example.agentweb.infra.runtime.RuntimeCapabilityMaterializer;
import com.example.agentweb.infra.runtime.RuntimeSecretResolver;
import com.example.agentweb.infra.runtime.SqliteChatRunRuntimeHandleStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.agentweb.app.orchestration.OrchestrationCapacityGuard;
import java.time.Clock;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 公共 Runtime feature flag、唯一 Launcher 与恢复依赖的生产装配测试。
 *
 * @author alex
 * @since 2026-08-01
 */
class CommonRuntimeConfigurationTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            RuntimeTestDependencies.class,
                            ModeConfiguration.class,
                            CapabilityCatalogProperties.class,
                            CommonRuntimeConfiguration.class);

    @Test
    void assemblesTheOrdinaryChatRuntimeAndOneSecretStore() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(ChatRunLauncher.class))
                    .isInstanceOf(RunOriginRoutingChatRunLauncher.class);
            assertThat(context).hasSingleBean(ChatRunExecutor.class);
            assertThat(context).hasSingleBean(ChatRunRuntimeLauncher.class);
            assertThat(context).hasSingleBean(
                    ExecutionPlanProviderRegistry.class);
            assertThat(context).hasSingleBean(AgentExecutionGateway.class);
            assertThat(context.getBean(AgentExecutionGateway.class))
                    .isInstanceOf(RoutingAgentGateway.class);
            assertThat(context).hasSingleBean(RuntimePreflightGateway.class);
            assertThat(context).hasSingleBean(RuntimeCapabilityMaterializer.class);
            assertThat(context).hasSingleBean(CapabilityArtifactRegistry.class);
            assertThat(context).hasSingleBean(RuntimeSecretResolver.class);
            assertThat(context.getBean(RuntimeSecretResolver.class))
                    .isSameAs(context.getBean(SubAgentSecretWriter.class));
            assertThat(context).hasSingleBean(ChatRunRecoveryService.class);
            assertThat(context).hasSingleBean(
                    DefaultChatRunRuntimeTerminationReconciler.class);
            assertThat(context).hasSingleBean(
                    SqliteChatRunRuntimeOutputQuery.class);
            assertThat(context).hasSingleBean(
                    SqliteChatRunRuntimeHandleStore.class);
        });
    }

    @Test
    void enabledChatRuntimeRegistersOnlyTheChatPlanProvider() {
        contextRunner.withPropertyValues("agent.runtime.chat-enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(CommonRuntimeProperties.class).isChatEnabled()).isTrue();
            assertThat(context).hasSingleBean(ExecutionPlanProvider.class);
            ExecutionPlanProvider provider = context.getBean(ExecutionPlanProvider.class);
            assertThat(provider.supports(RunOrigin.CHAT)).isTrue();
            assertThat(provider.supports(RunOrigin.WORKBENCH)).isFalse();
        });
    }

    @Test
    void monitorExecutorRunsFiveConcurrentBlockingTasksAndCapacityGuardIsWired() {
        contextRunner.withPropertyValues("agent.runtime.max-concurrent-sub-processes=4").run(context -> {
            assertThat(context).hasNotFailed();
            Executor monitor = context.getBean("commonRuntimeMonitorExecutor", Executor.class);
            CountDownLatch started = new CountDownLatch(5);
            CountDownLatch release = new CountDownLatch(1);
            for (int i = 0; i < 5; i++) {
                monitor.execute(() -> {
                    started.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            boolean allStarted = started.await(2, TimeUnit.SECONDS);
            release.countDown();
            assertThat(allStarted).isTrue();

            OrchestrationCapacityGuard guard = context.getBean(OrchestrationCapacityGuard.class);
            assertThat(guard.maxCapacity()).isEqualTo(4);
            assertThat(guard.availablePermits()).isEqualTo(4);
        });
    }

    @Configuration(proxyBeanMethods = false)
    @Import({
            ChatRunExecutor.class,
            ChatRunRecoveryService.class,
            DefaultChatRunRuntimeTerminationReconciler.class,
            SqliteChatRunRuntimeOutputQuery.class,
            SqliteChatRunRuntimeHandleStore.class
    })
    static class RuntimeTestDependencies {

        @Bean(name = "agentExecutor")
        Executor agentExecutor() {
            return Runnable::run;
        }

        @Bean
        ChatRunQueryService chatRunQueryService() {
            return mock(ChatRunQueryService.class);
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        com.example.agentweb.app.mode.HandoffFilePort handoffFilePort() {
            return mock(com.example.agentweb.app.mode.HandoffFilePort.class);
        }

        @Bean
        ChatRunLifecycleService chatRunLifecycleService() {
            return mock(ChatRunLifecycleService.class);
        }

        @Bean
        AgentGateway agentGateway() {
            return mock(AgentGateway.class);
        }

        @Bean
        SessionRepository sessionRepository() {
            return mock(SessionRepository.class);
        }

        @Bean
        ChatRunPromptBuilder chatRunPromptBuilder() {
            return mock(ChatRunPromptBuilder.class);
        }

        @Bean
        ChatRunEventBufferFactory chatRunEventBufferFactory() {
            return mock(ChatRunEventBufferFactory.class);
        }

        @Bean
        ChatToolInvocationTrackerFactory chatToolInvocationTrackerFactory() {
            return mock(ChatToolInvocationTrackerFactory.class);
        }

        @Bean
        ChatRunRepository chatRunRepository() {
            return mock(ChatRunRepository.class);
        }

        @Bean
        SkillCatalog skillCatalog() {
            return Collections::emptyList;
        }

        @Bean
        McpServerCatalog mcpServerCatalog() {
            return Collections::emptyList;
        }

        @Bean
        JdbcTemplate jdbcTemplate() {
            return mock(JdbcTemplate.class);
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }
}
