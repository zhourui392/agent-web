package com.example.agentweb.interfaces.orchestration;

import com.example.agentweb.app.orchestration.chatmcp.ProposeWorkflowDraftCommand;
import com.example.agentweb.app.orchestration.chatmcp.WorkflowChatMcpToolService;
import com.example.agentweb.app.orchestration.chatmcp.WorkflowMcpLease;
import com.example.agentweb.app.orchestration.chatmcp.WorkflowMcpLeaseStore;
import com.example.agentweb.app.orchestration.chatmcp.WorkflowMcpToolResult;
import com.example.agentweb.infra.orchestration.InternalWorkflowMcpFilter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link InternalWorkflowMcpFilter} 与 {@link InternalWorkflowMcpController} 安全边界及 JSON-RPC 契约测试。
 *
 * @author zhourui
 * @since 2026-12-21
 */
class InternalWorkflowMcpFilterAndControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String VALID_TOKEN = "valid-ephemeral-token";
    private static final WorkflowMcpLease LEASE = new WorkflowMcpLease(
            "run-1", "sess-1", "user-1", false, "/repo/app",
            Instant.parse("2026-12-21T12:00:00Z"));

    private WorkflowMcpLeaseStore leaseStore;
    private WorkflowChatMcpToolService toolService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        leaseStore = mock(WorkflowMcpLeaseStore.class);
        toolService = mock(WorkflowChatMcpToolService.class);
        when(leaseStore.verify(VALID_TOKEN)).thenReturn(Optional.of(LEASE));
        mvc = MockMvcBuilders
                .standaloneSetup(new InternalWorkflowMcpController(toolService, MAPPER))
                .addFilters(new InternalWorkflowMcpFilter(leaseStore))
                .build();
    }

    @Test
    void rejectsForwardingHeadersNonLoopbackAndInvalidTokens() throws Exception {
        String initBody = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";

        mvc.perform(post(InternalWorkflowMcpFilter.INTERNAL_MCP_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Forwarded-For", "1.2.3.4")
                        .header("Authorization", "Bearer " + VALID_TOKEN)
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            return req;
                        })
                        .content(initBody))
                .andExpect(status().isForbidden());

        mvc.perform(post(InternalWorkflowMcpFilter.INTERNAL_MCP_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + VALID_TOKEN)
                        .with(req -> {
                            req.setRemoteAddr("10.0.0.5");
                            return req;
                        })
                        .content(initBody))
                .andExpect(status().isForbidden());

        mvc.perform(post(InternalWorkflowMcpFilter.INTERNAL_MCP_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer bad-token")
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            return req;
                        })
                        .content(initBody))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void servesInitializeAndListsAllSixTools() throws Exception {
        mvc.perform(post(InternalWorkflowMcpFilter.INTERNAL_MCP_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + VALID_TOKEN)
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            return req;
                        })
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.serverInfo.name").value("agent_workflow"));

        MvcResult res = mvc.perform(post(InternalWorkflowMcpFilter.INTERNAL_MCP_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + VALID_TOKEN)
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            return req;
                        })
                        .content("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode tools = MAPPER.readTree(res.getResponse().getContentAsString()).path("result").path("tools");
        assertEquals(6, tools.size());
    }

    @Test
    void dispatchesProposeClarifyAndCancelToolCalls() throws Exception {
        when(toolService.proposeWorkflowPlan(eq(LEASE), any(ProposeWorkflowDraftCommand.class)))
                .thenReturn(WorkflowMcpToolResult.ok(Map.of("created", false, "draft", Map.of("title", "导出"))));
        when(toolService.submitClarification(eq(LEASE), eq("plan-1"), eq(3L), eq(List.of())))
                .thenReturn(WorkflowMcpToolResult.ok(Map.of("ok", true)));
        when(toolService.cancelWorkflowPlan(eq(LEASE), eq("plan-1"), eq(4L), eq(false), eq("stop")))
                .thenReturn(WorkflowMcpToolResult.ok(Map.of("accepted", true)));

        String propose = callJson(10, "propose_workflow_plan",
                "{\"title\":\"导出\",\"requirement_text\":\"异步导出\"}");
        MvcResult r1 = postLoopback(propose);
        JsonNode p1 = MAPPER.readTree(r1.getResponse().getContentAsString()).path("result");
        assertFalse(p1.path("isError").asBoolean());
        verify(toolService).proposeWorkflowPlan(eq(LEASE), any(ProposeWorkflowDraftCommand.class));

        postLoopback(callJson(11, "submit_workflow_clarification",
                "{\"plan_id\":\"plan-1\",\"expected_version\":3,\"answers\":[]}"));
        verify(toolService).submitClarification(eq(LEASE), eq("plan-1"), eq(3L), eq(List.of()));

        postLoopback(callJson(12, "cancel_workflow_plan",
                "{\"plan_id\":\"plan-1\",\"expected_version\":4,\"release_lane\":false,\"reason\":\"stop\"}"));
        verify(toolService).cancelWorkflowPlan(eq(LEASE), eq("plan-1"), eq(4L), eq(false), eq("stop"));
    }

    private MvcResult postLoopback(String body) throws Exception {
        return mvc.perform(post(InternalWorkflowMcpFilter.INTERNAL_MCP_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + VALID_TOKEN)
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            return req;
                        })
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
    }

    private String callJson(int id, String toolName, String argsJson) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id
                + ",\"method\":\"tools/call\",\"params\":{\"name\":\"" + toolName
                + "\",\"arguments\":" + argsJson + "}}";
    }
}
