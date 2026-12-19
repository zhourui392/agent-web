package com.example.agentweb.app.orchestration.port;

import com.example.agentweb.app.orchestration.OrchestrationLease;

import java.util.Optional;

/**
 * Port managing run-scoped ephemeral leases authenticating master agent calls to
 * the loopback-only internal orchestration MCP endpoint.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public interface OrchestrationLeasePort {

    /**
     * Issues a new ephemeral lease and returns its one-time raw bearer token.
     *
     * @param request lease issuance request
     * @return issued lease and raw token
     */
    IssuedOrchestrationLease issue(IssueLeaseRequest request);

    /**
     * Verifies a bearer token and returns its active lease if valid and unexpired.
     *
     * @param rawToken bearer token from {@code Authorization} header
     * @return active lease when valid
     */
    Optional<OrchestrationLease> verify(String rawToken);

    /**
     * Immediately revokes any lease bound to the given parent run ID.
     *
     * @param parentRunId parent ChatRun ID
     */
    void revokeByRun(String parentRunId);
}
