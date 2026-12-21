package com.example.agentweb.app.orchestration.inbox;

import com.example.agentweb.app.lane.LaneProvisioningPort;
import com.example.agentweb.app.orchestration.workflow.WorkflowEventPublisher;
import com.example.agentweb.domain.worktree.WorkspacePathPolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;

/**
 * Bundles runtime adapters and configuration flags consumed by {@link WorkflowPlanAppService}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowPlanDeps {

    private final LaneProvisioningPort laneProvisioningPort;
    private final WorkspacePathPolicy pathPolicy;
    private final WorkflowEventPublisher eventPublisher;
    private final Clock clock;
    private final boolean stateMachineEnabled;

    /**
     * Constructs the dependency bundle.
     *
     * @param laneProvisioningPort lane provisioning port
     * @param pathPolicy           workspace path whitelist policy
     * @param eventPublisher       workflow event publisher
     * @param clock                wall clock
     * @param stateMachineEnabled  feature flag {@code agent.orchestration.state-machine-enabled}
     */
    public WorkflowPlanDeps(LaneProvisioningPort laneProvisioningPort,
                            WorkspacePathPolicy pathPolicy,
                            WorkflowEventPublisher eventPublisher,
                            Clock clock,
                            @Value("${agent.orchestration.state-machine-enabled:false}")
                            boolean stateMachineEnabled) {
        this.laneProvisioningPort = laneProvisioningPort;
        this.pathPolicy = pathPolicy;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.stateMachineEnabled = stateMachineEnabled;
    }

    /**
     * Returns the lane provisioning port.
     *
     * @return lane provisioning port
     */
    public LaneProvisioningPort laneProvisioningPort() {
        return laneProvisioningPort;
    }

    /**
     * Returns the workspace path policy.
     *
     * @return path policy
     */
    public WorkspacePathPolicy pathPolicy() {
        return pathPolicy;
    }

    /**
     * Returns the workflow event publisher.
     *
     * @return event publisher
     */
    public WorkflowEventPublisher eventPublisher() {
        return eventPublisher;
    }

    /**
     * Returns the wall clock.
     *
     * @return clock
     */
    public Clock clock() {
        return clock;
    }

    /**
     * Returns whether state-machine creation is enabled.
     *
     * @return feature flag value
     */
    public boolean stateMachineEnabled() {
        return stateMachineEnabled;
    }
}
