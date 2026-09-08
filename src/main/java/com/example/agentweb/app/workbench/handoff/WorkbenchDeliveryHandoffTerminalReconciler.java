package com.example.agentweb.app.workbench.handoff;

import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunStatus;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoff;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoffRepository;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoffStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;

/**
 * 目标 Run 终态收敛交接状态；幂等，不启动 CLI。
 *
 * @author alex
 * @since 2026-09-08
 */
@Component
public class WorkbenchDeliveryHandoffTerminalReconciler {

    private static final Logger log = LoggerFactory.getLogger(
            WorkbenchDeliveryHandoffTerminalReconciler.class);

    private final WorkbenchDeliveryHandoffRepository handoffRepository;

    public WorkbenchDeliveryHandoffTerminalReconciler(
            WorkbenchDeliveryHandoffRepository handoffRepository) {
        this.handoffRepository = Objects.requireNonNull(
                handoffRepository, "handoffRepository");
    }

    @Transactional(rollbackFor = Exception.class)
    public void markRunningForTargetRun(ChatRun run) {
        Objects.requireNonNull(run, "run");
        if (run.getStatus() != ChatRunStatus.RUNNING
                && run.getStatus() != ChatRunStatus.CANCEL_REQUESTED) {
            return;
        }
        Optional<WorkbenchDeliveryHandoff> found =
                handoffRepository.findByTargetRunId(run.getId().getValue());
        if (found.isEmpty()) {
            return;
        }
        WorkbenchDeliveryHandoff handoff = found.get();
        long expectedVersion = handoff.getVersion();
        try {
            handoff.markRunning(run.getId().getValue());
            if (handoff.getVersion() != expectedVersion) {
                handoffRepository.update(handoff, expectedVersion);
            }
        } catch (RuntimeException failure) {
            log.warn("handoff running reconcile failed for run {}: {}",
                    run.getId().getValue(), failure.toString());
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void reconcileTargetRun(ChatRun run) {
        Objects.requireNonNull(run, "run");
        if (!run.isTerminal()) {
            return;
        }
        Optional<WorkbenchDeliveryHandoff> found =
                handoffRepository.findByTargetRunId(run.getId().getValue());
        if (found.isEmpty()) {
            return;
        }
        WorkbenchDeliveryHandoffStatus terminal = mapTerminal(run.getStatus());
        if (terminal == null) {
            return;
        }
        WorkbenchDeliveryHandoff handoff = found.get();
        long expectedVersion = handoff.getVersion();
        try {
            handoff.markTerminal(
                    run.getId().getValue(),
                    terminal,
                    run.getFailureCode());
            if (handoff.getVersion() != expectedVersion) {
                handoffRepository.update(handoff, expectedVersion);
            }
        } catch (RuntimeException failure) {
            log.warn("handoff terminal reconcile failed for run {}: {}",
                    run.getId().getValue(), failure.toString());
        }
    }

    private static WorkbenchDeliveryHandoffStatus mapTerminal(ChatRunStatus status) {
        if (status == ChatRunStatus.SUCCEEDED) {
            return WorkbenchDeliveryHandoffStatus.SUCCEEDED;
        }
        if (status == ChatRunStatus.FAILED) {
            return WorkbenchDeliveryHandoffStatus.FAILED;
        }
        if (status == ChatRunStatus.INTERRUPTED
                || status == ChatRunStatus.CANCELLED) {
            return WorkbenchDeliveryHandoffStatus.INTERRUPTED;
        }
        return null;
    }
}
