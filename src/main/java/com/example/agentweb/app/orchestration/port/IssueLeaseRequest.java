package com.example.agentweb.app.orchestration.port;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.domain.mode.OrchestrationPolicy;
import lombok.Builder;

/**
 * Request to issue an ephemeral run-scoped orchestration lease.
 *
 * @param parentRunId parent ChatRun ID
 * @param userId      owning user ID, may be {@code null}
 * @param sessionId   chat session ID
 * @param workingDir  main workspace directory
 * @param policy      frozen orchestration policy
 * @param parentPlan  master agent base execution plan
 * @author zhourui
 * @since 2026-12-19
 */
@Builder
public record IssueLeaseRequest(
        String parentRunId,
        String userId,
        String sessionId,
        String workingDir,
        OrchestrationPolicy policy,
        AgentExecutionPlan parentPlan) {
}
