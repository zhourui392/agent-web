package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.domain.mode.OrchestrationPolicy;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * Active run-scoped authorization lease granted to a master agent session.
 * Lives outside {@code app..port..} so internal MCP controllers can inspect lease
 * metadata without violating ArchUnit port boundaries.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Getter
public final class OrchestrationLease {

    private final String parentRunId;
    private final String userId;
    private final String sessionId;
    private final String workingDir;
    private final OrchestrationPolicy policy;
    private final AgentExecutionPlan parentPlan;
    private final Instant issuedAt;
    private final Instant expiresAt;

    /**
     * Constructs an immutable orchestration lease from specification fields.
     *
     * @param spec lease attributes
     */
    public OrchestrationLease(Spec spec) {
        Objects.requireNonNull(spec, "spec must not be null");
        this.parentRunId = requireText(spec.parentRunId(), "parentRunId");
        this.userId = spec.userId();
        this.sessionId = requireText(spec.sessionId(), "sessionId");
        this.workingDir = requireText(spec.workingDir(), "workingDir");
        this.policy = Objects.requireNonNull(spec.policy(), "policy must not be null");
        this.parentPlan = Objects.requireNonNull(spec.parentPlan(), "parentPlan must not be null");
        this.issuedAt = Objects.requireNonNull(spec.issuedAt(), "issuedAt must not be null");
        this.expiresAt = Objects.requireNonNull(spec.expiresAt(), "expiresAt must not be null");
    }

    /**
     * Checks whether this lease has expired at the given instant.
     *
     * @param now current time
     * @return {@code true} if expired
     */
    public boolean isExpired(Instant now) {
        return !now.isBefore(expiresAt);
    }

    private static String requireText(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    /**
     * Construction specification for {@link OrchestrationLease}.
     *
     * @param parentRunId parent ChatRun ID
     * @param userId      owning user ID, may be {@code null} for local mode
     * @param sessionId   chat session ID
     * @param workingDir  main workspace directory
     * @param policy      frozen orchestration policy
     * @param parentPlan  parent execution plan
     * @param issuedAt    issuance instant
     * @param expiresAt   expiration instant
     * @since 2026-12-19
     */
    @Builder
    public record Spec(
            String parentRunId,
            String userId,
            String sessionId,
            String workingDir,
            OrchestrationPolicy policy,
            AgentExecutionPlan parentPlan,
            Instant issuedAt,
            Instant expiresAt) {
    }
}
