package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.orchestration.WorkflowRecoveryRunner;
import com.example.agentweb.app.orchestration.WorkflowRecoveryRunner.RecoverySummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Triggers startup reconciliation of non-terminal {@code STATE_MACHINE} plans
 * once the Spring application context is ready (D-09, R11).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowStartupRecoveryListener {

    private static final Logger LOG = LoggerFactory.getLogger(WorkflowStartupRecoveryListener.class);

    private final WorkflowRecoveryRunner recoveryRunner;
    private final WorkflowStateMachineEngine engine;
    private final boolean enabled;

    /**
     * Constructs the startup recovery listener.
     *
     * @param recoveryRunner startup recovery reconciler
     * @param engine         state-machine engine receiving safe re-dispatch callbacks
     * @param enabled        whether the state-machine feature flag is enabled
     */
    public WorkflowStartupRecoveryListener(
            WorkflowRecoveryRunner recoveryRunner,
            WorkflowStateMachineEngine engine,
            @Value("${agent.orchestration.state-machine-enabled:false}") boolean enabled) {
        this.recoveryRunner = Objects.requireNonNull(recoveryRunner, "recoveryRunner");
        this.engine = Objects.requireNonNull(engine, "engine");
        this.enabled = enabled;
    }

    /**
     * Reconciles active workflow plans when {@code ApplicationReadyEvent} fires.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!enabled) {
            LOG.info("workflow-startup-recovery skipped (state-machine disabled)");
            return;
        }
        try {
            RecoverySummary summary = recoveryRunner.reconcile(plan -> engine.kick(plan.getId()));
            LOG.info("workflow-startup-recovery completed redispatched={} intervention={} interrupted={} skipped={}",
                    summary.redispatched(),
                    summary.movedToIntervention(),
                    summary.interruptedDelegations(),
                    summary.skippedHumanWait());
        } catch (RuntimeException ex) {
            LOG.warn("workflow-startup-recovery failed reason={}", ex.getMessage(), ex);
        }
    }
}
