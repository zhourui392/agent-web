package com.example.agentweb.app.lane;

import com.example.agentweb.app.lane.port.LaneEnvRenderer;
import com.example.agentweb.app.lane.port.LanePortProbe;
import com.example.agentweb.app.lane.port.LaneWorktreeGateway;
import com.example.agentweb.domain.worktree.WorkspacePathPolicy;
import org.springframework.stereotype.Component;

/**
 * Aggregates the external adapter ports consumed by {@link LaneProvisionerService}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class LaneRuntimeAdapters {

    private final LanePortProbe portProbe;
    private final LaneEnvRenderer envRenderer;
    private final LaneWorktreeGateway worktreeGateway;
    private final WorkspacePathPolicy pathPolicy;

    /**
     * Constructs the adapter bundle.
     *
     * @param portProbe       loopback port probe
     * @param envRenderer     env template renderer
     * @param worktreeGateway Git worktree gateway
     * @param pathPolicy      workspace path whitelist policy
     */
    public LaneRuntimeAdapters(LanePortProbe portProbe,
                               LaneEnvRenderer envRenderer,
                               LaneWorktreeGateway worktreeGateway,
                               WorkspacePathPolicy pathPolicy) {
        this.portProbe = portProbe;
        this.envRenderer = envRenderer;
        this.worktreeGateway = worktreeGateway;
        this.pathPolicy = pathPolicy;
    }

    /**
     * Returns the loopback port probe port.
     *
     * @return port probe
     */
    public LanePortProbe portProbe() {
        return portProbe;
    }

    /**
     * Returns the env template renderer port.
     *
     * @return env renderer
     */
    public LaneEnvRenderer envRenderer() {
        return envRenderer;
    }

    /**
     * Returns the Git worktree gateway port.
     *
     * @return worktree gateway
     */
    public LaneWorktreeGateway worktreeGateway() {
        return worktreeGateway;
    }

    /**
     * Returns the workspace path policy port.
     *
     * @return path policy
     */
    public WorkspacePathPolicy pathPolicy() {
        return pathPolicy;
    }
}
