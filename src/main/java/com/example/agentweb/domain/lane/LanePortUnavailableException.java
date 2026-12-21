package com.example.agentweb.domain.lane;

/**
 * Raised when a loopback port probe finds a planned lane port already bound.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public class LanePortUnavailableException extends RuntimeException {

    private final String serviceId;
    private final int port;

    /**
     * Creates a port-unavailable exception.
     *
     * @param serviceId service whose port is occupied
     * @param port      occupied TCP port
     * @param cause     underlying bind failure
     */
    public LanePortUnavailableException(String serviceId, int port, Throwable cause) {
        super("Port " + port + " already in use for service " + serviceId, cause);
        this.serviceId = serviceId;
        this.port = port;
    }

    /**
     * Returns the affected service ID.
     *
     * @return service ID
     */
    public String getServiceId() {
        return serviceId;
    }

    /**
     * Returns the occupied port number.
     *
     * @return TCP port
     */
    public int getPort() {
        return port;
    }
}
