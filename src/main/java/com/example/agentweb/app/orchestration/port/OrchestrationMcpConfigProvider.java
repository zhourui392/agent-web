package com.example.agentweb.app.orchestration.port;

/**
 * Supplies runtime endpoint and approval-mode configuration for the internal
 * orchestration MCP server.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public interface OrchestrationMcpConfigProvider {

    /**
     * Returns the loopback HTTP URL of the internal orchestration MCP endpoint.
     *
     * @return internal MCP endpoint URL
     */
    String internalMcpEndpoint();

    /**
     * Returns the Codex {@code default_tools_approval_mode} value to inject.
     *
     * @return approval mode token
     */
    String approvalMode();
}
