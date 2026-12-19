package com.example.agentweb.app.chatrun;

/**
 * Lifecycle hook notifying the orchestration context when a parent {@code ChatRun}
 * is cancelled or reaches a terminal state.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public interface ChatRunOrchestrationHook {

    /**
     * Immediately revokes the run's orchestration lease token so subsequent MCP
     * callbacks fail with HTTP 401 before async stop processing finishes.
     *
     * @param parentRunId parent ChatRun ID
     */
    void revokeLeaseImmediately(String parentRunId);

    /**
     * Revokes the lease and cascades stop requests to all active delegations.
     *
     * @param parentRunId parent ChatRun ID
     */
    void onParentStopRequested(String parentRunId);

    /**
     * Cleans up lease state and stops any lingering active delegations once the
     * parent run enters a terminal state.
     *
     * @param parentRunId parent ChatRun ID
     */
    void onParentTerminal(String parentRunId);
}
