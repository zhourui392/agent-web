package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.chatmcp.WorkflowMcpLease;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link InMemoryWorkflowMcpLeaseStore} 签发、校验、重签吊销与过期清理测试。
 *
 * @author zhourui
 * @since 2026-12-21
 */
class InMemoryWorkflowMcpLeaseStoreTest {

    @Test
    void issuesVerifiesReplacesRevokesAndExpiresLeases() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-21T06:00:00Z"));
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        InMemoryWorkflowMcpLeaseStore store = new InMemoryWorkflowMcpLeaseStore(clock);
        WorkflowMcpLease firstLease = new WorkflowMcpLease(
                "run-1", "sess-1", "user-1", false, "/repo", now.get().plus(Duration.ofMinutes(10)));

        String t1 = store.issue(firstLease);
        assertEquals("user-1", store.verify(t1).orElseThrow().userId());

        String t2 = store.issue(firstLease);
        assertNotEquals(t1, t2);
        assertTrue(store.verify(t1).isEmpty());
        assertTrue(store.verify(t2).isPresent());

        store.revokeByRunId("run-1");
        assertTrue(store.verify(t2).isEmpty());

        String t3 = store.issue(firstLease);
        now.set(now.get().plus(Duration.ofMinutes(11)));
        assertTrue(store.verify(t3).isEmpty());
    }
}
