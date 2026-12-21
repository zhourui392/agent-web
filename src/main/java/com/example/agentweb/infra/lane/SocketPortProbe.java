package com.example.agentweb.infra.lane;

import com.example.agentweb.app.lane.port.LanePortProbe;
import com.example.agentweb.domain.lane.LanePortUnavailableException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Map;

/**
 * Probes TCP port availability on the loopback interface using {@link ServerSocket}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class SocketPortProbe implements LanePortProbe {

    private static final int BACKLOG = 1;

    @Override
    public boolean isPortAvailable(int port) {
        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(false);
            socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), BACKLOG);
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    @Override
    public void requirePortsAvailable(Map<String, Integer> plannedPorts) {
        if (plannedPorts == null || plannedPorts.isEmpty()) {
            return;
        }
        for (Map.Entry<String, Integer> entry : plannedPorts.entrySet()) {
            Integer port = entry.getValue();
            if (port == null) {
                continue;
            }
            try (ServerSocket socket = new ServerSocket()) {
                socket.setReuseAddress(false);
                socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), BACKLOG);
            } catch (IOException ex) {
                throw new LanePortUnavailableException(entry.getKey(), port, ex);
            }
        }
    }
}
