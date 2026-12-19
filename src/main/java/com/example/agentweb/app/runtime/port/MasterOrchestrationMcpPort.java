package com.example.agentweb.app.runtime.port;

import com.example.agentweb.domain.mode.OrchestrationPolicy;
import lombok.Builder;

import java.util.Optional;

/**
 * Port invoked by {@link com.example.agentweb.app.runtime.ChatExecutionPlanProvider}
 * to issue a run-scoped lease and bind the internal orchestration MCP endpoint
 * for a master agent session.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public interface MasterOrchestrationMcpPort {

    /**
     * Issues a lease and returns an MCP binding for the given master run context,
     * or empty if orchestration is disabled or unavailable.
     *
     * @param context master run context
     * @return optional MCP binding
     */
    Optional<OrchestrationMcpBinding> bindForMasterRun(MasterOrchestrationContext context);

    /**
     * Immutable context describing a master agent run requesting orchestration tools.
     *
     * @param parentRunId parent ChatRun ID
     * @param userId      owning user ID
     * @param sessionId   chat session ID
     * @param workingDir  main workspace directory
     * @param policy      frozen orchestration policy from {@code ModeSnapshot}
     * @param basePlan    master agent base execution plan (without MCP binding)
     * @since 2026-12-19
     */
    @Builder
    record MasterOrchestrationContext(
            String parentRunId,
            String userId,
            String sessionId,
            String workingDir,
            OrchestrationPolicy policy,
            AgentExecutionPlan basePlan) {
    }
}
