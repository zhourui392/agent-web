package com.example.agentweb.app.orchestration.port;

import com.example.agentweb.app.orchestration.OrchestrationLease;

import java.util.Objects;

/**
 * Issued lease paired with its one-time raw bearer token.
 * The raw token is masked in {@link #toString()}.
 *
 * @param lease    lease metadata
 * @param rawToken one-time raw bearer token for child env injection
 * @author zhourui
 * @since 2026-12-19
 */
public record IssuedOrchestrationLease(OrchestrationLease lease, String rawToken) {

    /**
     * Validates non-null lease and non-blank token.
     *
     * @param lease    lease metadata
     * @param rawToken raw bearer token
     */
    public IssuedOrchestrationLease {
        Objects.requireNonNull(lease, "lease must not be null");
        if (rawToken == null || rawToken.trim().isEmpty()) {
            throw new IllegalArgumentException("rawToken must not be blank");
        }
    }

    @Override
    public String toString() {
        return "IssuedOrchestrationLease{parentRunId='" + lease.getParentRunId()
                + "', rawToken='[REDACTED]'}";
    }
}
