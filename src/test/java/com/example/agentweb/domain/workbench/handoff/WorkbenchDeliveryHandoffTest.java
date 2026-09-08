package com.example.agentweb.domain.workbench.handoff;

import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.WorkbenchId;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 成果交接状态迁移测试。
 *
 * @author alex
 * @since 2026-09-08
 */
class WorkbenchDeliveryHandoffTest {

    private static final Instant NOW = Instant.parse("2026-09-08T08:00:00Z");
    private static final String HASH =
            CanonicalHashing.sha256("artifact-body");
    private static final String FINGERPRINT =
            CanonicalHashing.sha256("fingerprint");

    @Test
    void should_ConvergeIdempotently_OnRepeatedTerminal() {
        WorkbenchDeliveryHandoff handoff = submitted();
        handoff.markRunning("run-1");
        handoff.markTerminal("run-1", WorkbenchDeliveryHandoffStatus.SUCCEEDED, null);
        handoff.markTerminal("run-1", WorkbenchDeliveryHandoffStatus.SUCCEEDED, null);

        assertEquals(WorkbenchDeliveryHandoffStatus.SUCCEEDED, handoff.getStatus());
        assertEquals(2L, handoff.getVersion());
    }

    @Test
    void should_AllowSubmittedToSucceeded_WithoutObservedRunning() {
        WorkbenchDeliveryHandoff handoff = submitted();
        handoff.markTerminal("run-1", WorkbenchDeliveryHandoffStatus.FAILED, "BOOT");

        assertEquals(WorkbenchDeliveryHandoffStatus.FAILED, handoff.getStatus());
        assertEquals("BOOT", handoff.getFailureCode());
    }

    @Test
    void should_RejectConflictingTerminalOrWrongRun() {
        WorkbenchDeliveryHandoff handoff = submitted();
        handoff.markTerminal("run-1", WorkbenchDeliveryHandoffStatus.SUCCEEDED, null);

        assertThrows(IllegalStateException.class,
                () -> handoff.markTerminal(
                        "run-1", WorkbenchDeliveryHandoffStatus.FAILED, "X"));
        assertThrows(IllegalArgumentException.class,
                () -> handoff.markRunning("run-other"));
    }

    @Test
    void should_MatchReplayFingerprint() {
        WorkbenchDeliveryHandoff handoff = submitted();
        assertTrue(handoff.matchesReplay("idem-1", FINGERPRINT));
    }

    private WorkbenchDeliveryHandoff submitted() {
        return WorkbenchDeliveryHandoff.submit(
                "handoff-1", WorkbenchId.of("wb-1"), "artifact-1", 1L, HASH,
                "design-stage", 1L, FINGERPRINT, "idem-1", "run-1",
                OwnerReference.of("owner-1", "Alex"), NOW);
    }
}
