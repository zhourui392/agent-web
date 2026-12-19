package com.example.agentweb.domain.orchestration;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link AgentDelegation} state machine and resume invariants.
 *
 * @author zhourui
 * @since 2026-12-19
 */
class AgentDelegationTest {

    private static final Instant T0 = Instant.parse("2026-12-19T12:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-19T12:00:10Z");
    private static final Instant T2 = Instant.parse("2026-12-19T12:00:20Z");

    @Test
    void fullWriteLifecycleTransitionsAndResumeGuardWork() {
        AgentDelegation del = newWriteDelegation("del-1", 1);

        assertEquals(DelegationStatus.PENDING, del.getStatus());
        assertEquals(0L, del.getVersion());
        assertTrue(del.bindWorktree("{\"worktreeRoot\":\"/tmp/wt\"}"));
        assertEquals(DelegationIntegrationStatus.UNMERGED, del.getIntegrationStatus());
        assertEquals(DelegationCleanupStatus.ACTIVE, del.getCleanupStatus());
        assertTrue(del.markRunning("{\"executionId\":\"e\",\"handleId\":\"h\"}", T1));
        assertTrue(del.recordResumeId("thread-abc"));
        assertTrue(del.appendOutput("hello "));
        assertTrue(del.appendOutput("world"));
        assertEquals("hello world", del.getOutputText());
        assertTrue(del.beginSnapshotting());
        assertTrue(del.succeed("{\"worktreeRoot\":\"/tmp/wt\",\"snap\":true}", T2));
        assertEquals(DelegationStatus.SUCCEEDED, del.getStatus());
        assertFalse(del.appendOutput("ignored"));
        assertFalse(del.requestCancellation(T2));

        del.requireResumable();

        assertTrue(del.recordCleanup(DelegationCleanupStatus.CLEANED, null));
        assertEquals(DelegationIntegrationStatus.DISCARDED, del.getIntegrationStatus());
        assertThrows(IllegalStateException.class, del::requireResumable);
    }

    @Test
    void interruptPreservesActiveWorktreeForManualHandling() {
        AgentDelegation del = newWriteDelegation("del-int", 1);
        del.bindWorktree("{\"worktreeRoot\":\"/tmp/wt-keep\"}");
        del.markRunning("{\"executionId\":\"e\",\"handleId\":\"h\"}", T1);

        assertTrue(del.interrupt("restart", T2));
        assertEquals(DelegationStatus.INTERRUPTED, del.getStatus());
        assertEquals(AgentDelegation.FAILURE_RESTART_INTERRUPTED, del.getFailureCode());
        assertEquals("{\"worktreeRoot\":\"/tmp/wt-keep\"}", del.getWorktreeJson());
        assertEquals(DelegationIntegrationStatus.UNMERGED, del.getIntegrationStatus());
        assertEquals(DelegationCleanupStatus.ACTIVE, del.getCleanupStatus());
    }

    @Test
    void pendingCancellationTransitionsDirectlyToCancelled() {
        AgentDelegation del = newWriteDelegation("del-cancel", 1);

        assertTrue(del.requestCancellation(T1));
        assertEquals(DelegationStatus.CANCELLED, del.getStatus());
        assertEquals(T1, del.getFinishedAt());
    }

    private AgentDelegation newWriteDelegation(String id, int seq) {
        return AgentDelegation.create(AgentDelegation.DelegationState.builder()
                .id(id)
                .parentRunId("run-1")
                .agentId("agent-1")
                .revision(1)
                .sequenceNo(seq)
                .taskPrompt("Edit code")
                .workspaceMode(DelegationWorkspaceMode.ISOLATED_WRITE)
                .snapshotJson("{\"agentId\":\"agent-1\",\"revision\":1}")
                .createdAt(T0)
                .build());
    }
}
