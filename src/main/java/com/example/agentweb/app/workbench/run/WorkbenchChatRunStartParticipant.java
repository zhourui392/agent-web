package com.example.agentweb.app.workbench.run;

import com.example.agentweb.app.chatrun.ChatRunStartParticipant;
import com.example.agentweb.app.workbench.handoff.WorkbenchDeliveryHandoffTerminalReconciler;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.chatrun.RunOrigin;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Workbench Run 进入 RUNNING 时收敛关联交接为 RUNNING。
 *
 * @author alex
 * @since 2026-09-08
 */
@Component
public final class WorkbenchChatRunStartParticipant
        implements ChatRunStartParticipant {

    private final ChatRunRepository runRepository;
    private final WorkbenchDeliveryHandoffTerminalReconciler handoffReconciler;

    public WorkbenchChatRunStartParticipant(
            ChatRunRepository runRepository,
            WorkbenchDeliveryHandoffTerminalReconciler handoffReconciler) {
        this.runRepository = Objects.requireNonNull(
                runRepository, "runRepository");
        this.handoffReconciler = Objects.requireNonNull(
                handoffReconciler, "handoffReconciler");
    }

    @Override
    public RunOrigin origin() {
        return RunOrigin.WORKBENCH;
    }

    @Override
    public void onStarted(ChatRunId runId) {
        if (runId == null) {
            return;
        }
        ChatRun run = runRepository.findById(runId).orElse(null);
        if (run == null) {
            return;
        }
        handoffReconciler.markRunningForTargetRun(run);
    }
}
