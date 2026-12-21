package com.example.agentweb.app.orchestration.inbox;

import com.example.agentweb.app.orchestration.workflow.WorkflowStateMachineEngine;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Bridges {@link WorkflowEngineTrigger} to {@link WorkflowStateMachineEngine#kick(String)}
 * without introducing a circular constructor dependency.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowEngineTriggerBridge implements WorkflowEngineTrigger {

    private final ObjectProvider<WorkflowStateMachineEngine> engineProvider;

    /**
     * Constructs the bridge.
     *
     * @param engineProvider lazy provider for the state-machine engine
     */
    public WorkflowEngineTriggerBridge(ObjectProvider<WorkflowStateMachineEngine> engineProvider) {
        this.engineProvider = engineProvider;
    }

    @Override
    public void kick(String planId) {
        WorkflowStateMachineEngine engine = engineProvider.getIfAvailable();
        if (engine != null) {
            engine.kick(planId);
        }
    }
}
