package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.orchestration.port.IssueLeaseRequest;
import com.example.agentweb.app.orchestration.port.IssuedOrchestrationLease;
import com.example.agentweb.app.orchestration.port.OrchestrationLeasePort;
import com.example.agentweb.app.orchestration.port.OrchestrationMcpConfigProvider;
import com.example.agentweb.app.runtime.port.MasterOrchestrationMcpPort;
import com.example.agentweb.app.runtime.port.OrchestrationMcpBinding;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Issues run-scoped leases and constructs the internal {@code agent_orchestrator}
 * MCP binding for master agent execution plans.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
public class OrchestrationMcpBinder implements MasterOrchestrationMcpPort {

    private final OrchestrationLeasePort leasePort;
    private final OrchestrationMcpConfigProvider configProvider;

    /**
     * Constructs the MCP binder.
     *
     * @param leasePort      run-scoped lease store port
     * @param configProvider internal MCP endpoint and approval-mode provider
     */
    public OrchestrationMcpBinder(OrchestrationLeasePort leasePort,
                                  OrchestrationMcpConfigProvider configProvider) {
        this.leasePort = leasePort;
        this.configProvider = configProvider;
    }

    @Override
    public Optional<OrchestrationMcpBinding> bindForMasterRun(MasterOrchestrationContext context) {
        if (context == null || context.policy() == null || !context.policy().isEnabled()) {
            return Optional.empty();
        }
        IssuedOrchestrationLease issued = leasePort.issue(IssueLeaseRequest.builder()
                .parentRunId(context.parentRunId())
                .userId(context.userId())
                .sessionId(context.sessionId())
                .workingDir(context.workingDir())
                .policy(context.policy())
                .parentPlan(context.basePlan())
                .build());
        return Optional.of(new OrchestrationMcpBinding(OrchestrationMcpBinding.Spec.builder()
                .serverId(OrchestrationMcpBinding.DEFAULT_SERVER_ID)
                .endpoint(configProvider.internalMcpEndpoint())
                .tokenEnvVar(OrchestrationMcpBinding.DEFAULT_TOKEN_ENV_VAR)
                .token(issued.rawToken())
                .startupTimeoutSeconds(OrchestrationMcpBinding.DEFAULT_STARTUP_TIMEOUT_SECONDS)
                .toolTimeoutSeconds(OrchestrationMcpBinding.DEFAULT_TOOL_TIMEOUT_SECONDS)
                .approvalMode(configProvider.approvalMode())
                .build()));
    }
}
