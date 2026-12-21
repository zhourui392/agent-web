package com.example.agentweb.interfaces.orchestration;

import com.example.agentweb.app.orchestration.chatmcp.ProposeWorkflowDraftCommand;
import com.example.agentweb.app.orchestration.chatmcp.WorkflowChatMcpToolService;
import com.example.agentweb.app.orchestration.chatmcp.WorkflowMcpLease;
import com.example.agentweb.app.orchestration.chatmcp.WorkflowMcpToolResult;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.ClarificationAnswer;
import com.example.agentweb.infra.orchestration.InternalWorkflowMcpFilter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 仅限 loopback 且持有效租约令牌的 JSON-RPC 2.0 Streamable HTTP 端点，
 * 向普通对话主进程暴露 6 个并行任务受控工具。
 *
 * @author zhourui
 * @since 2026-12-21
 */
@RestController
@RequestMapping(path = InternalWorkflowMcpFilter.INTERNAL_MCP_PATH)
public class InternalWorkflowMcpController {

    private static final String PROTOCOL_VERSION = "2025-03-26";
    private static final int ERR_INVALID_REQUEST = -32600;
    private static final int ERR_METHOD_NOT_FOUND = -32601;
    private static final int DEFAULT_LIST_LIMIT = 20;

    private final WorkflowChatMcpToolService toolService;
    private final ObjectMapper objectMapper;

    /**
     * 构造内部并行任务 MCP 控制器。
     *
     * @param toolService  工具编排服务
     * @param objectMapper JSON 序列化器
     */
    public InternalWorkflowMcpController(WorkflowChatMcpToolService toolService,
                                         ObjectMapper objectMapper) {
        this.toolService = toolService;
        this.objectMapper = objectMapper;
    }

    /**
     * 处理 MCP JSON-RPC 2.0 请求（{@code initialize}、{@code tools/list}、{@code tools/call}）。
     *
     * @param body    JSON-RPC 请求体
     * @param request 携带已校验 {@link WorkflowMcpLease} 的请求对象
     * @return JSON-RPC 响应
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> handle(@RequestBody JsonNode body,
                                                      HttpServletRequest request) {
        WorkflowMcpLease lease = (WorkflowMcpLease)
                request.getAttribute(InternalWorkflowMcpFilter.ATTR_LEASE);
        if (lease == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Missing verified workflow MCP lease"));
        }
        Object id = extractId(body);
        if (body == null || !"2.0".equals(body.path("jsonrpc").asText())) {
            return ResponseEntity.ok(rpcError(id, ERR_INVALID_REQUEST, "jsonrpc must be '2.0'"));
        }
        return dispatchMethod(body.path("method").asText(""), id, body.path("params"), lease);
    }

    private ResponseEntity<Map<String, Object>> dispatchMethod(String method,
                                                               Object id,
                                                               JsonNode params,
                                                               WorkflowMcpLease lease) {
        return switch (method) {
            case "initialize" -> ResponseEntity.ok(rpcResult(id, initializePayload()));
            case "notifications/initialized" -> ResponseEntity.accepted().body(Map.of());
            case "ping" -> ResponseEntity.ok(rpcResult(id, Map.of()));
            case "tools/list" -> ResponseEntity.ok(
                    rpcResult(id, Map.of("tools", WorkflowMcpToolSchemas.allTools())));
            case "tools/call" -> ResponseEntity.ok(handleToolCall(id, params, lease));
            default -> ResponseEntity.ok(rpcError(id, ERR_METHOD_NOT_FOUND, "Unknown method: " + method));
        };
    }

    private Map<String, Object> handleToolCall(Object id, JsonNode params, WorkflowMcpLease lease) {
        String name = params.path("name").asText("");
        JsonNode args = params.path("arguments");
        WorkflowMcpToolResult result = invokeTool(name, args, lease);
        Map<String, Object> block = Map.of("type", "text", "text", toJson(result.payload()));
        Map<String, Object> toolResponse = new LinkedHashMap<>();
        toolResponse.put("content", List.of(block));
        toolResponse.put("isError", result.error());
        return rpcResult(id, toolResponse);
    }

    private WorkflowMcpToolResult invokeTool(String name, JsonNode args, WorkflowMcpLease lease) {
        return switch (name) {
            case "list_lane_services" -> toolService.listLaneServices(lease);
            case "propose_workflow_plan" -> toolService.proposeWorkflowPlan(lease, toProposeCommand(args));
            case "list_workflow_plans" -> toolService.listWorkflowPlans(
                    lease, textOrNull(args, "bucket"), args.path("limit").asInt(DEFAULT_LIST_LIMIT));
            case "get_workflow_plan" -> toolService.getWorkflowPlan(lease, textOrNull(args, "plan_id"));
            case "submit_workflow_clarification" -> toolService.submitClarification(
                    lease, textOrNull(args, "plan_id"), longOrNull(args, "expected_version"),
                    readAnswers(args));
            case "cancel_workflow_plan" -> toolService.cancelWorkflowPlan(
                    lease, textOrNull(args, "plan_id"), longOrNull(args, "expected_version"),
                    boolOrNull(args, "release_lane"), textOrNull(args, "reason"));
            default -> WorkflowMcpToolResult.error("UNKNOWN_TOOL", "Unknown tool: " + name);
        };
    }

    private ProposeWorkflowDraftCommand toProposeCommand(JsonNode args) {
        return new ProposeWorkflowDraftCommand(
                textOrNull(args, "title"),
                textOrNull(args, "requirement_text"),
                textOrNull(args, "workspace_root"),
                readStringList(args, "target_services"),
                textOrNull(args, "hitl_policy"),
                boolOrNull(args, "force_design"),
                textOrNull(args, "rationale"));
    }

    private List<ClarificationAnswer> readAnswers(JsonNode args) {
        JsonNode array = args.get("answers");
        if (array == null || !array.isArray()) {
            return List.of();
        }
        List<ClarificationAnswer> values = new ArrayList<>();
        for (JsonNode item : array) {
            if (item != null && item.isObject()) {
                values.add(new ClarificationAnswer(
                        textOrNull(item, "question_id"),
                        textOrNull(item, "selected_option"),
                        textOrNull(item, "free_text")));
            }
        }
        return values;
    }

    private Map<String, Object> initializePayload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("protocolVersion", PROTOCOL_VERSION);
        payload.put("capabilities", Map.of("tools", Map.of()));
        payload.put("serverInfo", Map.of("name", "agent_workflow", "version", "1.0.0"));
        return payload;
    }

    private Map<String, Object> rpcResult(Object id, Object result) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("result", result);
        return response;
    }

    private Map<String, Object> rpcError(Object id, int code, String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", Map.of("code", code, "message", message));
        return response;
    }

    private Object extractId(JsonNode body) {
        if (body == null || !body.has("id") || body.get("id").isNull()) {
            return null;
        }
        JsonNode idNode = body.get("id");
        return idNode.isNumber() ? idNode.numberValue() : idNode.asText();
    }

    private String textOrNull(JsonNode node, String field) {
        JsonNode val = node.get(field);
        return (val == null || val.isNull() || !val.isTextual()) ? null : val.asText();
    }

    private Long longOrNull(JsonNode node, String field) {
        JsonNode val = node.get(field);
        return (val == null || val.isNull() || !val.isNumber()) ? null : val.asLong();
    }

    private Boolean boolOrNull(JsonNode node, String field) {
        JsonNode val = node.get(field);
        return (val == null || val.isNull() || !val.isBoolean()) ? null : val.asBoolean();
    }

    private List<String> readStringList(JsonNode node, String field) {
        JsonNode array = node.get(field);
        if (array == null || !array.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : array) {
            if (item.isTextual() && !item.asText().isBlank()) {
                values.add(item.asText());
            }
        }
        return values;
    }

    private String toJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            return "{\"errorCode\":\"SERIALIZATION_FAILED\"}";
        }
    }
}
