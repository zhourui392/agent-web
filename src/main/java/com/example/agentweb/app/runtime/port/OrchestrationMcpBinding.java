package com.example.agentweb.app.runtime.port;

import lombok.Builder;
import lombok.Getter;

import java.util.Arrays;

/**
 * Built-in controlled orchestration MCP server binding injected exclusively
 * into a master agent's execution plan ({@code depth = 0}).
 *
 * <p>The bearer token is stored in a defensive {@code char[]} and is never
 * included in {@link #toString()}.</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Getter
public final class OrchestrationMcpBinding {

    /** Default MCP server identifier registered in Codex CLI. */
    public static final String DEFAULT_SERVER_ID = "agent_orchestrator";
    /** Default environment variable used to pass the ephemeral lease token. */
    public static final String DEFAULT_TOKEN_ENV_VAR = "AGENT_WEB_ORCH_TOKEN";
    /** Default MCP startup timeout in seconds. */
    public static final int DEFAULT_STARTUP_TIMEOUT_SECONDS = 15;
    /** Default MCP tool timeout in seconds (exceeds max wait timeout of 120s). */
    public static final int DEFAULT_TOOL_TIMEOUT_SECONDS = 150;
    /** Default approval mode for the built-in controlled orchestration MCP. */
    public static final String DEFAULT_APPROVAL_MODE = "approve";

    private final String serverId;
    private final String endpoint;
    private final String tokenEnvVar;
    private final char[] token;
    private final int startupTimeoutSeconds;
    private final int toolTimeoutSeconds;
    private final String approvalMode;

    /**
     * Constructs an orchestration MCP binding from validated specification values.
     *
     * @param spec immutable binding specification
     */
    public OrchestrationMcpBinding(Spec spec) {
        if (spec == null) {
            throw new IllegalArgumentException("spec must not be null");
        }
        this.serverId = isBlank(spec.serverId()) ? DEFAULT_SERVER_ID : spec.serverId().trim();
        this.endpoint = requireText(spec.endpoint(), "endpoint");
        this.tokenEnvVar = isBlank(spec.tokenEnvVar()) ? DEFAULT_TOKEN_ENV_VAR : spec.tokenEnvVar().trim();
        if (isBlank(spec.token())) {
            throw new IllegalArgumentException("token must not be blank");
        }
        this.token = spec.token().toCharArray();
        this.startupTimeoutSeconds = spec.startupTimeoutSeconds() > 0
                ? spec.startupTimeoutSeconds() : DEFAULT_STARTUP_TIMEOUT_SECONDS;
        this.toolTimeoutSeconds = spec.toolTimeoutSeconds() > 0
                ? spec.toolTimeoutSeconds() : DEFAULT_TOOL_TIMEOUT_SECONDS;
        this.approvalMode = spec.approvalMode() == null ? DEFAULT_APPROVAL_MODE : spec.approvalMode().trim();
    }

    /**
     * Returns a fresh String copy of the ephemeral lease token for child env injection.
     *
     * @return bearer lease token
     */
    public String copyToken() {
        return new String(token);
    }

    /**
     * Zeroes out the in-memory token array when no longer needed.
     */
    public void clearToken() {
        Arrays.fill(token, '\0');
    }

    @Override
    public String toString() {
        return "OrchestrationMcpBinding{serverId='" + serverId
                + "', endpoint='" + endpoint
                + "', tokenEnvVar='" + tokenEnvVar
                + "', token='[REDACTED]'}";
    }

    private static String requireText(String value, String field) {
        if (isBlank(value)) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * Construction specification for {@link OrchestrationMcpBinding}.
     *
     * @param serverId              MCP server identifier
     * @param endpoint              loopback HTTP MCP endpoint URL
     * @param tokenEnvVar           environment variable name for the bearer token
     * @param token                 ephemeral bearer lease token
     * @param startupTimeoutSeconds startup timeout in seconds
     * @param toolTimeoutSeconds    tool call timeout in seconds
     * @param approvalMode          Codex MCP {@code default_tools_approval_mode}
     * @since 2026-12-19
     */
    @Builder
    public record Spec(
            String serverId,
            String endpoint,
            String tokenEnvVar,
            String token,
            int startupTimeoutSeconds,
            int toolTimeoutSeconds,
            String approvalMode) {
    }
}
