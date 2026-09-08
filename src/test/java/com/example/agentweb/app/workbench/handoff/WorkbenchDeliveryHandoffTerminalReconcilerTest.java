package com.example.agentweb.app.workbench.handoff;

import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ExecutionContextReference;
import com.example.agentweb.domain.chatrun.RunOrigin;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoff;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoffRepository;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoffStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 目标 Run 终态收敛交接状态。
 *
 * @author alex
 * @since 2026-09-08
 */
@ExtendWith(MockitoExtension.class)
class WorkbenchDeliveryHandoffTerminalReconcilerTest {

    private static final Instant NOW = Instant.parse("2026-09-08T16:00:00Z");
    private static final String HASH =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Mock private WorkbenchDeliveryHandoffRepository handoffRepository;

    private WorkbenchDeliveryHandoffTerminalReconciler reconciler;

    @BeforeEach
    void setUp() {
        reconciler = new WorkbenchDeliveryHandoffTerminalReconciler(
                handoffRepository);
    }

    @Test
    void should_MarkRunning_When_TargetRunRunning() {
        WorkbenchDeliveryHandoff handoff = submitted("run-run");
        when(handoffRepository.findByTargetRunId("run-run"))
                .thenReturn(Optional.of(handoff));
        ChatRun run = ChatRun.submit(
                ChatRunId.of("run-run"), "session-1", 1L, "idem", false,
                RunOrigin.WORKBENCH,
                ExecutionContextReference.of("ctx", "run-run"), NOW);
        run.start(NOW);

        reconciler.markRunningForTargetRun(run);

        ArgumentCaptor<WorkbenchDeliveryHandoff> captor =
                ArgumentCaptor.forClass(WorkbenchDeliveryHandoff.class);
        verify(handoffRepository).update(captor.capture(), eq(0L));
        assertEquals(WorkbenchDeliveryHandoffStatus.RUNNING,
                captor.getValue().getStatus());
    }

    @Test
    void should_MarkSucceeded_When_TargetRunSucceeded() {
        WorkbenchDeliveryHandoff handoff = submitted("run-1");
        when(handoffRepository.findByTargetRunId("run-1"))
                .thenReturn(Optional.of(handoff));
        ChatRun run = terminalSucceeded("run-1");

        reconciler.reconcileTargetRun(run);

        ArgumentCaptor<WorkbenchDeliveryHandoff> captor =
                ArgumentCaptor.forClass(WorkbenchDeliveryHandoff.class);
        verify(handoffRepository).update(captor.capture(), eq(0L));
        assertEquals(WorkbenchDeliveryHandoffStatus.SUCCEEDED,
                captor.getValue().getStatus());
    }

    @Test
    void should_MarkInterrupted_When_TargetRunInterrupted() {
        WorkbenchDeliveryHandoff handoff = submitted("run-2");
        when(handoffRepository.findByTargetRunId("run-2"))
                .thenReturn(Optional.of(handoff));
        ChatRun run = ChatRun.submit(
                ChatRunId.of("run-2"), "session-1", 1L, "idem", false,
                RunOrigin.WORKBENCH,
                ExecutionContextReference.of("ctx", "run-2"), NOW);
        run.start(NOW);
        run.interrupt("restart", NOW.plusSeconds(1));

        reconciler.reconcileTargetRun(run);

        ArgumentCaptor<WorkbenchDeliveryHandoff> captor =
                ArgumentCaptor.forClass(WorkbenchDeliveryHandoff.class);
        verify(handoffRepository).update(captor.capture(), eq(0L));
        assertEquals(WorkbenchDeliveryHandoffStatus.INTERRUPTED,
                captor.getValue().getStatus());
    }

    private static WorkbenchDeliveryHandoff submitted(String runId) {
        return WorkbenchDeliveryHandoff.submit(
                "handoff-1", WorkbenchId.of("wb-1"), "art-1", 1L, HASH,
                "stage-design", 1L, HASH, "idem-h", runId,
                OwnerReference.of("o1", "Alex"), NOW);
    }

    private static ChatRun terminalSucceeded(String runId) {
        ChatRun run = ChatRun.submit(
                ChatRunId.of(runId), "session-1", 1L, "idem", false,
                RunOrigin.WORKBENCH,
                ExecutionContextReference.of("ctx", runId), NOW);
        run.start(NOW);
        run.succeed(9L, 0, NOW.plusSeconds(1));
        return run;
    }
}
