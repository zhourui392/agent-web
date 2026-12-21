package com.example.agentweb.domain.orchestration;

/**
 * Execution engine governing how an {@link OrchestrationPlan} advances.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public enum ExecutionEngineMode {
    /** Backend-resident persistent state machine engine. */
    STATE_MACHINE,
    /** Legacy master-agent driven in-session MCP orchestration. */
    LEGACY_MCP
}
