package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.port.OrchestrationLeasePort;
import com.example.agentweb.app.orchestration.port.OrchestrationMcpConfigProvider;
import com.example.agentweb.config.runtime.CommonRuntimeProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Registers the loopback-only {@link InternalOrchestrationMcpFilter} before
 * {@code SessionAuthFilter} and exposes internal MCP endpoint configuration.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Configuration
public class OrchestrationSecurityConfig {

    private static final int INTERNAL_MCP_FILTER_ORDER = 1;
    private static final String DEFAULT_SERVER_PORT = "18092";

    /**
     * Registers {@link InternalOrchestrationMcpFilter} at order 1 (before {@code SessionAuthFilter}).
     *
     * @param leasePort ephemeral lease store
     * @return filter registration bean
     */
    @Bean
    public FilterRegistrationBean<InternalOrchestrationMcpFilter> internalOrchestrationMcpFilterRegistration(
            OrchestrationLeasePort leasePort) {
        FilterRegistrationBean<InternalOrchestrationMcpFilter> registration =
                new FilterRegistrationBean<>(new InternalOrchestrationMcpFilter(leasePort));
        registration.addUrlPatterns(InternalOrchestrationMcpFilter.INTERNAL_MCP_PATH);
        registration.setOrder(INTERNAL_MCP_FILTER_ORDER);
        return registration;
    }

    /**
     * Supplies the loopback endpoint URL and approval mode for the internal orchestration MCP.
     *
     * @param environment       Spring environment supplying active server port
     * @param runtimeProperties runtime properties supplying approval mode
     * @return MCP config provider
     */
    @Bean
    public OrchestrationMcpConfigProvider orchestrationMcpConfigProvider(
            Environment environment,
            CommonRuntimeProperties runtimeProperties) {
        return new OrchestrationMcpConfigProvider() {
            @Override
            public String internalMcpEndpoint() {
                String port = environment.getProperty("local.server.port");
                if (port == null || port.isBlank()) {
                    port = environment.getProperty("server.port", DEFAULT_SERVER_PORT);
                }
                return "http://127.0.0.1:" + port + InternalOrchestrationMcpFilter.INTERNAL_MCP_PATH;
            }

            @Override
            public String approvalMode() {
                return runtimeProperties.getOrchestrationMcpApprovalMode();
            }
        };
    }
}
