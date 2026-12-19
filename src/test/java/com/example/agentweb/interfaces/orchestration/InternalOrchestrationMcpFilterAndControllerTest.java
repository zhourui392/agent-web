package com.example.agentweb.interfaces.orchestration;

import com.example.agentweb.app.auth.AuthAppService;
import com.example.agentweb.app.orchestration.OrchestrationAppService;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.McpToolResult;
import com.example.agentweb.app.orchestration.port.IssueLeaseRequest;
import com.example.agentweb.app.orchestration.port.IssuedOrchestrationLease;
import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.OrchestrationMcpBinding;
import com.example.agentweb.app.runtime.port.SubAgentBinding;
import com.example.agentweb.domain.capability.CapabilityArtifactRegistry;
import com.example.agentweb.domain.mode.OrchestrationPolicy;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import com.example.agentweb.infra.auth.AuthProperties;
import com.example.agentweb.infra.auth.SessionAuthFilter;
import com.example.agentweb.infra.auth.ThreadLocalUserContext;
import com.example.agentweb.infra.orchestration.InMemoryOrchestrationLeaseStore;
import com.example.agentweb.infra.orchestration.InternalOrchestrationMcpFilter;
import com.example.agentweb.infra.runtime.ProcessEnvironmentSanitizer;
import com.example.agentweb.infra.runtime.RuntimeCapabilityMaterialization;
import com.example.agentweb.infra.runtime.RuntimeCapabilityMaterializer;
import com.example.agentweb.infra.runtime.RuntimeCommandFactory;
import com.example.agentweb.infra.runtime.RuntimeOutputRedactor;
import com.example.agentweb.infra.runtime.RuntimeWorkspaceMaterializer;
import com.example.agentweb.support.OrchestrationTestFixtures;
import com.example.agentweb.support.RealTempDir;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Security and anti-recursion tests covering T12 for {@link InternalOrchestrationMcpFilter},
 * {@link InternalOrchestrationMcpController}, {@link SessionAuthFilter},
 * {@link RuntimeCommandFactory}, {@link RuntimeCapabilityMaterializer}, and
 * {@link ProcessEnvironmentSanitizer}.
 *
 * @author zhourui
 * @since 2026-12-19
 */
class InternalOrchestrationMcpFilterAndControllerTest {

    private static final int EXPECTED_TOOL_COUNT = 7;
    private static final int HTTP_FORBIDDEN = 403;
    private static final int HTTP_UNAUTHORIZED = 401;
    private static final int HTTP_OK = 200;

    @RealTempDir
    Path tempDir;

    private InMemoryOrchestrationLeaseStore leaseStore;
    private InternalOrchestrationMcpFilter filter;
    private InternalOrchestrationMcpController controller;
    private OrchestrationAppService appService;
    private IssuedOrchestrationLease issued;

    @BeforeEach
    void setUp() throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-12-19T12:00:00Z"), ZoneOffset.UTC);
        leaseStore = new InMemoryOrchestrationLeaseStore(clock);
        filter = new InternalOrchestrationMcpFilter(leaseStore);
        appService = mock(OrchestrationAppService.class);
        controller = new InternalOrchestrationMcpController(appService);
        Path repo = Files.createDirectory(tempDir.resolve("repo"));
        AgentExecutionPlan plan = OrchestrationTestFixtures.readOnlyPlan("run-1", repo);
        issued = leaseStore.issue(IssueLeaseRequest.builder()
                .parentRunId("run-1")
                .userId("alice")
                .sessionId("sess-1")
                .workingDir(repo.toString())
                .policy(OrchestrationPolicy.builder().enabled(true).build())
                .parentPlan(plan)
                .build());
    }

    @Test
    void rejectsForwardingHeadersNonLoopbackAndInvalidOrRevokedTokens() throws Exception {
        assertEquals(HTTP_FORBIDDEN, runFilter("127.0.0.1", "10.0.0.1", null, issued.rawToken()));
        assertEquals(HTTP_FORBIDDEN, runFilter("127.0.0.1", null, "for=10.0.0.1", issued.rawToken()));
        assertEquals(HTTP_FORBIDDEN, runFilter("10.0.0.2", null, null, issued.rawToken()));
        assertEquals(HTTP_UNAUTHORIZED, runFilter("127.0.0.1", null, null, "bad-token"));
        assertEquals(HTTP_UNAUTHORIZED, runFilter("127.0.0.1", null, null, null));

        leaseStore.revokeByRun("run-1");
        assertEquals(HTTP_UNAUTHORIZED, runFilter("127.0.0.1", null, null, issued.rawToken()));
    }

    @Test
    void sessionAuthFilterRefusesInternalMcpWhenFilterAttributeMissing() throws Exception {
        SessionAuthFilter sessionFilter = new SessionAuthFilter(
                new AuthProperties(), mock(AuthAppService.class), new ThreadLocalUserContext());
        MockHttpServletRequest req = new MockHttpServletRequest(
                "POST", InternalOrchestrationMcpFilter.INTERNAL_MCP_PATH);
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        sessionFilter.doFilter(req, res, chain);

        assertEquals(HTTP_UNAUTHORIZED, res.getStatus());
    }

    @Test
    void handlesInitializeToolsListAndToolsCallWithValidLease() throws Exception {
        when(appService.listRoleAgents(any()))
                .thenReturn(McpToolResult.ok(Map.of("roles", List.of("coder"))));
        ObjectMapper mapper = new ObjectMapper();
        MockHttpServletRequest req = new MockHttpServletRequest(
                "POST", InternalOrchestrationMcpFilter.INTERNAL_MCP_PATH);
        req.setAttribute(InternalOrchestrationMcpFilter.ATTR_LEASE, issued.lease());

        var init = controller.handle(mapper.readTree(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}"), req);
        assertEquals(HTTP_OK, init.getStatusCode().value());

        var list = controller.handle(mapper.readTree(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"), req);
        @SuppressWarnings("unchecked")
        List<?> tools = (List<?>) ((Map<?, ?>) list.getBody().get("result")).get("tools");
        assertEquals(EXPECTED_TOOL_COUNT, tools.size());

        var call = controller.handle(mapper.readTree(
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\","
                        + "\"params\":{\"name\":\"list_role_agents\",\"arguments\":{}}}"), req);
        assertEquals(HTTP_OK, call.getStatusCode().value());
        Map<?, ?> result = (Map<?, ?>) call.getBody().get("result");
        assertFalse((Boolean) result.get("isError"));
        assertTrue(result.get("content").toString().contains("coder"));
    }

    @Test
    void preventsOrchestrationMcpAndTokenLeakageToChildRoles() throws Exception {
        Path repo = Files.createDirectory(tempDir.resolve("anti-rec"));
        AgentExecutionPlan base = OrchestrationTestFixtures.readOnlyPlan("master-1", repo);
        OrchestrationMcpBinding binding = new OrchestrationMcpBinding(
                OrchestrationMcpBinding.Spec.builder()
                        .endpoint("http://127.0.0.1:18092/internal/mcp/orchestration")
                        .token(issued.rawToken())
                        .approvalMode("approve")
                        .build());
        assertFalse(binding.toString().contains(issued.rawToken()));

        AgentExecutionPlan masterPlan = base.withOrchestrationMcpBinding(binding);
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("rt")).materialize(masterPlan);
        List<String> masterTokens = new RuntimeCommandFactory("codex").create(masterPlan, workspace);
        assertTrue(masterTokens.contains("mcp_servers.agent_orchestrator.url=\"http://127.0.0.1:18092/internal/mcp/orchestration\""));
        assertTrue(masterTokens.contains("mcp_servers.agent_orchestrator.bearer_token_env_var=\"AGENT_WEB_ORCH_TOKEN\""));
        assertTrue(masterTokens.contains("mcp_servers.agent_orchestrator.default_tools_approval_mode=\"approve\""));

        SubAgentBinding subBinding = SubAgentBinding.builder()
                .agentId("agent-1")
                .revision(1)
                .configurationHash("a".repeat(64))
                .credentialReference("sub-agent-secret:TEST")
                .workspaceAccess(SubAgentWorkspaceAccess.ISOLATED_WRITE)
                .build();
        AgentExecutionPlan childPlan = new AgentExecutionPlan(
                base.getExecutionIdentity(), base.getRuntimeSelection(),
                base.getPromptPayload(), base.getWorkspaceLayout(),
                base.getCapabilityBinding(), base.getRuntimeLimits(), null, subBinding);
        assertThrows(IllegalStateException.class, () -> childPlan.withOrchestrationMcpBinding(binding));

        List<String> childTokens = new RuntimeCommandFactory("codex").create(childPlan, workspace);
        assertFalse(childTokens.toString().contains("agent_orchestrator"));

        Map<String, String> env = new HashMap<>();
        env.put("AGENT_WEB_ORCH_TOKEN", "secret");
        new ProcessEnvironmentSanitizer().sanitizeForSubAgent(env, "/tmp/home", "/tmp/codex");
        assertFalse(env.containsKey("AGENT_WEB_ORCH_TOKEN"));
    }

    @Test
    void capabilityMaterializerInjectsClearsAndRedactsOrchestrationToken() throws Exception {
        Path repo = Files.createDirectory(tempDir.resolve("cap-mat"));
        AgentExecutionPlan base = OrchestrationTestFixtures.readOnlyPlan("master-cap", repo);
        OrchestrationMcpBinding binding = new OrchestrationMcpBinding(
                OrchestrationMcpBinding.Spec.builder()
                        .endpoint("http://127.0.0.1:18092/internal/mcp/orchestration")
                        .token(issued.rawToken())
                        .approvalMode("approve")
                        .build());
        AgentExecutionPlan masterPlan = base.withOrchestrationMcpBinding(binding);
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("rt-cap")).materialize(masterPlan);
        RuntimeCapabilityMaterializer materializer = new RuntimeCapabilityMaterializer(
                Collections::emptyList,
                Collections::emptyList,
                ref -> new char[0],
                mock(CapabilityArtifactRegistry.class));

        try (RuntimeCapabilityMaterialization materialized = materializer.materialize(masterPlan, workspace)) {
            Map<String, String> env = new HashMap<>();
            materialized.applySecretEnvironment(env);
            assertEquals(issued.rawToken(), env.get(OrchestrationMcpBinding.DEFAULT_TOKEN_ENV_VAR));
            String redacted = materialized.redact(
                    "leak=" + issued.rawToken(), new RuntimeOutputRedactor());
            assertFalse(redacted.contains(issued.rawToken()));
            materialized.clearSecretEnvironment(env);
            assertFalse(env.containsKey(OrchestrationMcpBinding.DEFAULT_TOKEN_ENV_VAR));
        }
    }

    private int runFilter(String remoteAddr, String xff, String forwarded, String token)
            throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(
                "POST", InternalOrchestrationMcpFilter.INTERNAL_MCP_PATH);
        req.setRemoteAddr(remoteAddr);
        if (xff != null) {
            req.addHeader("X-Forwarded-For", xff);
        }
        if (forwarded != null) {
            req.addHeader("Forwarded", forwarded);
        }
        if (token != null) {
            req.addHeader("Authorization", "Bearer " + token);
        }
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res.getStatus();
    }
}
