package com.example.agentweb.domain.subagent;

import java.util.List;
import java.util.Optional;

/**
 * 子 agent 批次与调用写侧仓储。
 *
 * @author alex
 * @since 2026-11-07
 */
public interface SubAgentInvocationRepository {

    boolean existsBatch(String runId);

    void createBatch(String runId, String requestHash, String contextJson,
                     List<SubAgentInvocation> invocations);

    List<SubAgentInvocation> findByRunId(String runId);

    Optional<SubAgentInvocation> findById(String invocationId);

    void update(SubAgentInvocation invocation);

    void finishBatch(String runId, SubAgentBatchOutcome outcome, java.time.Instant finishedAt);
}
