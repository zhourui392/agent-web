package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.chatmcp.WorkflowMcpLease;
import com.example.agentweb.app.orchestration.chatmcp.WorkflowMcpLeaseStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 基于内存并发表的并行任务对话 MCP 临时租约存储实现。
 *
 * @author zhourui
 * @since 2026-12-21
 */
@Component
public class InMemoryWorkflowMcpLeaseStore implements WorkflowMcpLeaseStore {

    private static final int TOKEN_BYTES = 32;

    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final ConcurrentMap<String, WorkflowMcpLease> tokenToLease = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, String> runIdToToken = new ConcurrentHashMap<>();

    /**
     * 构造使用系统时钟的租约存储。
     *
     * @param clock 时钟
     */
    @Autowired
    public InMemoryWorkflowMcpLeaseStore(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public String issue(WorkflowMcpLease lease) {
        Objects.requireNonNull(lease, "lease");
        Instant now = clock.instant();
        evictExpired(now);
        revokeByRunId(lease.runId());
        String token = generateToken();
        tokenToLease.put(token, lease);
        runIdToToken.put(lease.runId(), token);
        return token;
    }

    @Override
    public Optional<WorkflowMcpLease> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        evictExpired(now);
        WorkflowMcpLease lease = tokenToLease.get(token.trim());
        if (lease == null || lease.isExpired(now)) {
            return Optional.empty();
        }
        return Optional.of(lease);
    }

    @Override
    public void revokeByRunId(String runId) {
        if (runId == null || runId.isBlank()) {
            return;
        }
        String token = runIdToToken.remove(runId);
        if (token != null) {
            tokenToLease.remove(token);
        }
    }

    private void evictExpired(Instant now) {
        tokenToLease.entrySet().removeIf(entry -> {
            if (entry.getValue().isExpired(now)) {
                runIdToToken.remove(entry.getValue().runId(), entry.getKey());
                return true;
            }
            return false;
        });
    }

    private String generateToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
