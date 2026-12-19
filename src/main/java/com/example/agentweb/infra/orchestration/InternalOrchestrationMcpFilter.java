package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.OrchestrationLease;
import com.example.agentweb.app.orchestration.port.OrchestrationLeasePort;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Security filter enforcing loopback-only access, no proxy forwarding headers,
 * and valid ephemeral Bearer lease authentication on {@code /internal/mcp/orchestration}.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public class InternalOrchestrationMcpFilter implements Filter {

    /** Internal loopback-only MCP endpoint path. */
    public static final String INTERNAL_MCP_PATH = "/internal/mcp/orchestration";
    /** Request attribute populated once the lease token passes verification. */
    public static final String ATTR_LEASE = "agent.orchestration.lease";

    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> LOOPBACK_ADDRESSES = Set.of(
            "127.0.0.1", "::1", "0:0:0:0:0:0:0:1");
    private static final List<String> FORBIDDEN_FORWARD_HEADERS = List.of(
            "X-Forwarded-For", "Forwarded", "X-Real-IP");

    private final OrchestrationLeasePort leasePort;

    /**
     * Constructs the internal MCP security filter.
     *
     * @param leasePort ephemeral run-scoped lease store
     */
    public InternalOrchestrationMcpFilter(OrchestrationLeasePort leasePort) {
        this.leasePort = leasePort;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;
        if (!matchesInternalPath(httpRequest)) {
            chain.doFilter(request, response);
            return;
        }
        if (hasForwardingHeader(httpRequest)) {
            writeError(httpResponse, HttpServletResponse.SC_FORBIDDEN,
                    "Forwarded requests are forbidden on internal MCP endpoint");
            return;
        }
        if (!isLoopback(httpRequest.getRemoteAddr())) {
            writeError(httpResponse, HttpServletResponse.SC_FORBIDDEN,
                    "Non-loopback origin is forbidden on internal MCP endpoint");
            return;
        }
        String token = extractBearerToken(httpRequest);
        Optional<OrchestrationLease> lease = token == null ? Optional.empty() : leasePort.verify(token);
        if (lease.isEmpty()) {
            writeError(httpResponse, HttpServletResponse.SC_UNAUTHORIZED,
                    "Invalid, expired, or revoked orchestration lease token");
            return;
        }
        httpRequest.setAttribute(ATTR_LEASE, lease.get());
        chain.doFilter(request, response);
    }

    private boolean matchesInternalPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        String path = (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx))
                ? uri.substring(ctx.length()) : uri;
        return INTERNAL_MCP_PATH.equals(path);
    }

    private boolean hasForwardingHeader(HttpServletRequest request) {
        for (String header : FORBIDDEN_FORWARD_HEADERS) {
            String value = request.getHeader(header);
            if (value != null && !value.trim().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private boolean isLoopback(String remoteAddr) {
        return remoteAddr != null && LOOPBACK_ADDRESSES.contains(remoteAddr.trim());
    }

    private String extractBearerToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String token = auth.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }

    private void writeError(HttpServletResponse response, int status, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"" + message + "\"}");
    }
}
