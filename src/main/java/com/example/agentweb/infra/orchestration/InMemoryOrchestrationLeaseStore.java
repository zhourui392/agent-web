package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.OrchestrationLease;
import com.example.agentweb.app.orchestration.port.IssueLeaseRequest;
import com.example.agentweb.app.orchestration.port.IssuedOrchestrationLease;
import com.example.agentweb.app.orchestration.port.OrchestrationLeasePort;
import com.example.agentweb.domain.shared.CanonicalHashing;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * In-memory ephemeral lease store backed by 256-bit {@link SecureRandom} tokens.
 * Only SHA-256 digests are retained in memory; raw tokens are never logged.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
public class InMemoryOrchestrationLeaseStore implements OrchestrationLeasePort {

    /** Default lease lifetime (4 hours). */
    public static final Duration DEFAULT_TTL = Duration.ofHours(4L);

    private static final int TOKEN_BYTE_LENGTH = 32;

    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final ConcurrentMap<String, OrchestrationLease> byTokenHash = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, String> tokenHashByRunId = new ConcurrentHashMap<>();

    /**
     * Constructs the in-memory lease store.
     *
     * @param clock wall clock for issuance and expiration checks
     */
    public InMemoryOrchestrationLeaseStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public IssuedOrchestrationLease issue(IssueLeaseRequest request) {
        revokeByRun(request.parentRunId());
        Instant issuedAt = clock.instant();
        Instant expiresAt = issuedAt.plus(DEFAULT_TTL);
        OrchestrationLease lease = new OrchestrationLease(OrchestrationLease.Spec.builder()
                .parentRunId(request.parentRunId())
                .userId(request.userId())
                .sessionId(request.sessionId())
                .workingDir(request.workingDir())
                .policy(request.policy())
                .parentPlan(request.parentPlan())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .build());
        String rawToken = generateToken();
        String tokenHash = CanonicalHashing.sha256(rawToken);
        byTokenHash.put(tokenHash, lease);
        tokenHashByRunId.put(request.parentRunId(), tokenHash);
        return new IssuedOrchestrationLease(lease, rawToken);
    }

    @Override
    public Optional<OrchestrationLease> verify(String rawToken) {
        if (rawToken == null || rawToken.trim().isEmpty()) {
            return Optional.empty();
        }
        String tokenHash = CanonicalHashing.sha256(rawToken.trim());
        OrchestrationLease lease = byTokenHash.get(tokenHash);
        if (lease == null) {
            return Optional.empty();
        }
        if (lease.isExpired(clock.instant())) {
            byTokenHash.remove(tokenHash, lease);
            tokenHashByRunId.remove(lease.getParentRunId(), tokenHash);
            return Optional.empty();
        }
        return Optional.of(lease);
    }

    @Override
    public void revokeByRun(String parentRunId) {
        if (parentRunId == null || parentRunId.trim().isEmpty()) {
            return;
        }
        String tokenHash = tokenHashByRunId.remove(parentRunId.trim());
        if (tokenHash != null) {
            byTokenHash.remove(tokenHash);
        }
    }

    private String generateToken() {
        byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
