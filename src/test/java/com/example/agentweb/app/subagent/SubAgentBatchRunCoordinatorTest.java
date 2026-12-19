package com.example.agentweb.app.subagent;

import com.example.agentweb.app.chatrun.ChatRunLifecycleService;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeObservation;
import com.example.agentweb.app.runtime.port.RuntimeTerminationReason;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.chatrun.ChatRunStatus;
import com.example.agentweb.domain.subagent.SubAgentBatchOutcome;
import com.example.agentweb.domain.subagent.SubAgentInvocation;
import com.example.agentweb.domain.subagent.SubAgentInvocationRepository;
import com.example.agentweb.domain.subagent.SubAgentInvocationStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 子调用终态汇总、部分成功和单项取消测试。
 *
 * @author alex
 * @since 2026-11-07
 */
@ExtendWith(MockitoExtension.class)
class SubAgentBatchRunCoordinatorTest {

    private static final Instant NOW = Instant.parse("2026-11-07T00:00:00Z");
    private static final String RUN_ID = "run-1";

    @Mock private SubAgentInvocationRepository invocationRepository;
    @Mock private ChatRunRepository runRepository;
    @Mock private ChatRunLifecycleService lifecycleService;
    @Mock private SubAgentSnapshotCodec snapshotCodec;
    @Mock private ChatRun run;

    private SubAgentBatchRunCoordinator coordinator;

    @BeforeEach
    void setUp() {
        coordinator = new SubAgentBatchRunCoordinator(
                invocationRepository, runRepository, lifecycleService,
                snapshotCodec, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void preservesSuccessfulOutputWhenAnotherInvocationFails() {
        SubAgentInvocation successful = runningInvocation(
                "inv-1", "agent-a", 0, "snapshot-a", "successful output");
        SubAgentInvocation failed = runningInvocation(
                "inv-2", "agent-b", 1, "snapshot-b", "partial output");
        when(invocationRepository.findByRunId(RUN_ID))
                .thenReturn(List.of(successful, failed));
        when(invocationRepository.findById("inv-1"))
                .thenReturn(Optional.of(successful));
        when(invocationRepository.findById("inv-2"))
                .thenReturn(Optional.of(failed));
        when(runRepository.findById(ChatRunId.of(RUN_ID)))
                .thenReturn(Optional.of(run));
        when(run.isTerminal()).thenReturn(false);
        when(run.getStatus()).thenReturn(ChatRunStatus.PENDING);
        when(snapshotCodec.readSnapshot("snapshot-a")).thenReturn(snapshot(
                "agent-a", "Reviewer", "reviewer"));
        when(snapshotCodec.readSnapshot("snapshot-b")).thenReturn(snapshot(
                "agent-b", "Tester", "tester"));

        coordinator.recordTermination(
                "inv-1", RuntimeObservation.terminated(
                        handle("inv-1"), 0,
                        RuntimeTerminationReason.COMPLETED, 10L),
                0, RuntimeTerminationReason.COMPLETED);
        coordinator.recordTermination(
                "inv-2", RuntimeObservation.terminated(
                        handle("inv-2"), 1,
                        RuntimeTerminationReason.COMPLETED, 10L),
                1, RuntimeTerminationReason.COMPLETED);

        verify(invocationRepository).finishBatch(
                eq(RUN_ID), eq(SubAgentBatchOutcome.PARTIAL_SUCCESS), any());
        ArgumentCaptor<String> response = ArgumentCaptor.forClass(String.class);
        verify(lifecycleService).completeSubAgentBatch(
                eq(ChatRunId.of(RUN_ID)), response.capture(),
                eq(false), eq(false), anyString());
        org.junit.jupiter.api.Assertions.assertTrue(
                response.getValue().contains("successful output"));
        org.junit.jupiter.api.Assertions.assertTrue(
                response.getValue().contains("partial output"));
        org.junit.jupiter.api.Assertions.assertTrue(
                response.getValue().contains("FAILED"));
    }

    @Test
    void returnsThePersistedHandleWhenOneInvocationIsCancelled() {
        SubAgentInvocation invocation = new SubAgentInvocation(
                "inv-1", RUN_ID, "agent-a", 1, 0, "snapshot-a", NOW);
        RuntimeHandle handle = handle("inv-1");
        when(invocationRepository.findById("inv-1"))
                .thenReturn(Optional.of(invocation));
        when(runRepository.findById(ChatRunId.of(RUN_ID)))
                .thenReturn(Optional.of(run));
        when(run.getStatus()).thenReturn(ChatRunStatus.RUNNING);
        when(snapshotCodec.readSnapshot("snapshot-a")).thenReturn(snapshot(
                "agent-a", "Reviewer", "reviewer"));

        coordinator.markStarted("inv-1", handle);
        Optional<RuntimeHandle> cancellation = coordinator.requestCancellation(
                "inv-1");

        assertEquals(SubAgentInvocationStatus.CANCEL_REQUESTED,
                invocation.getStatus());
        assertEquals(Optional.of(handle), cancellation);
    }

    private SubAgentInvocation runningInvocation(
            String id, String agentId, int ordinal,
            String snapshotJson, String output) {
        SubAgentInvocation invocation = new SubAgentInvocation(
                id, RUN_ID, agentId, 1, ordinal, snapshotJson, NOW);
        invocation.start("{\"executionId\":\"" + id
                + "\",\"handleId\":\"handle-" + id + "\"}", NOW);
        invocation.appendOutput(output);
        return invocation;
    }

    private SubAgentSnapshotCodec.ExecutionSnapshot snapshot(
            String agentId, String displayName, String mentionName) {
        return new SubAgentSnapshotCodec.ExecutionSnapshot(
                agentId, 1, mentionName, displayName, null);
    }

    private RuntimeHandle handle(String invocationId) {
        return new RuntimeHandle(invocationId, "handle-" + invocationId);
    }
}
