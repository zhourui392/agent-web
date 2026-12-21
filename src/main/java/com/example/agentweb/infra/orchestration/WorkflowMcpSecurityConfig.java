package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.chatmcp.WorkflowMcpLeaseStore;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 通过 {@link FilterRegistrationBean} 注册 {@link InternalWorkflowMcpFilter}，
 * 避免被 {@code @WebMvcTest} 控制器切片自动加载。
 *
 * @author zhourui
 * @since 2026-12-21
 */
@Configuration
public class WorkflowMcpSecurityConfig {

    /** 位于 SecurityHeadersFilter(0) 之后、SessionAuthFilter(2) 之前。 */
    private static final int WORKFLOW_MCP_FILTER_ORDER = 1;

    /**
     * 注册内部并行任务 MCP 安全过滤器。
     *
     * @param leaseStore 临时租约存储
     * @return 过滤器注册 Bean
     */
    @Bean
    public FilterRegistrationBean<InternalWorkflowMcpFilter> internalWorkflowMcpFilterRegistration(
            WorkflowMcpLeaseStore leaseStore) {
        FilterRegistrationBean<InternalWorkflowMcpFilter> registration =
                new FilterRegistrationBean<>(new InternalWorkflowMcpFilter(leaseStore));
        registration.addUrlPatterns("/*");
        registration.setOrder(WORKFLOW_MCP_FILTER_ORDER);
        return registration;
    }
}
