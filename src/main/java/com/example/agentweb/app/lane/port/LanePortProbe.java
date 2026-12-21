package com.example.agentweb.app.lane.port;

import java.util.Map;

/**
 * Loopback TCP port availability probe port for lane provisioning.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public interface LanePortProbe {

    /**
     * Checks whether the given TCP port can currently be bound on loopback.
     *
     * @param port port number
     * @return {@code true} if available
     */
    boolean isPortAvailable(int port);

    /**
     * Verifies every planned port is free on loopback, throwing on the first occupied port.
     *
     * @param plannedPorts mapping of {@code serviceId -> port}
     */
    void requirePortsAvailable(Map<String, Integer> plannedPorts);
}
