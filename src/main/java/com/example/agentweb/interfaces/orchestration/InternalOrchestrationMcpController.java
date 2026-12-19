package com.example.agentweb.interfaces.orchestration;

import com.example.agentweb.app.orchestration.DelegationRuntimeCoordinator;
import com.example.agentweb.app.orchestration.OrchestrationAppService;
import com.example.agentweb.app.orchestration.OrchestrationLease;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.McpToolResult;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.SpawnDelegationCommand;
import com.example.agentweb.infra.orchestration.InternalOrchestrationMcpFilter;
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
 * Loopback-only JSON-RPC 2.0 Streamable HTTP endpoint exposing the 7 controlled
 * orchestration tools exclusively to authenticated master agent runs.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@RestController
@RequestMapping(path = InternalOrchestrationMcpFilter.INTERNAL_MCP_PATH)
public class InternalOrchestrationMcpController {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PROTOCOL_VERSION = "2025-03-26";
    private static final int ERR_INVALID_REQUEST = -32600;
    private static final int ERR_METHOD_NOT_FOUND = -32601;

    private final OrchestrationAppService appService;

    /**
     * Constructs the internal MCP controller.
     *
     * @param appService orchestration application service
     */
    public InternalOrchestrationMcpController(OrchestrationAppService appService) {
        this.appService = appService;
    }

    /**
     * Handles JSON-RPC 2.0 MCP requests ({@code initialize}, {@code tools/list}, {@code tools/call}).
     *
     * @param body    JSON-RPC request body
     * @param request servlet request carrying verified {@link OrchestrationLease}
     * @return JSON-RPC 2.0 response entity
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> handle(@RequestBody JsonNode body,
                                                      HttpServletRequest request) {
        OrchestrationLease lease = (OrchestrationLease)
                request.getAttribute(InternalOrchestrationMcpFilter.ATTR_LEASE);
        if (lease == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Missing verified orchestration lease"));
        }
        Object id = extractId(body);
        if (body == null || !"2.0".equals(body.path("jsonrpc").asText())) {
            return ResponseEntity.ok(rpcError(id, ERR_INVALID_REQUEST, "jsonrpc must be '2.0'"));
        }
        String method = body.path("method").asText("");
        return dispatchMethod(method, id, body.path("params"), lease);
    }

    private ResponseEntity<Map<String, Object>> dispatchMethod(String method,
                                                               Object id,
                                                               JsonNode params,
                                                               OrchestrationLease lease) {
        return switch (method) {
            case "initialize" -> ResponseEntity.ok(rpcResult(id, initializePayload()));
            case "notifications/initialized" -> ResponseEntity.accepted().body(Map.of());
            case "ping" -> ResponseEntity.ok(rpcResult(id, Map.of()));
            case "tools/list" -> ResponseEntity.ok(
                    rpcResult(id, Map.of("tools", OrchestrationMcpToolSchemas.allTools())));
            case "tools/call" -> ResponseEntity.ok(handleToolCall(id, params, lease));
            default -> ResponseEntity.ok(rpcError(id, ERR_METHOD_NOT_FOUND, "Unknown method: " + method));
        };
    }

    private Map<String, Object> handleToolCall(Object id, JsonNode params, OrchestrationLease lease) {
        String name = params.path("name").asText("");
        JsonNode args = params.path("arguments");
        McpToolResult result = invokeTool(name, args, lease);
        Map<String, Object> block = Map.of("type", "text", "text", toJson(result.payload()));
        Map<String, Object> toolResponse = new LinkedHashMap<>();
        toolResponse.put("content", List.of(block));
        toolResponse.put("isError", result.error());
        return rpcResult(id, toolResponse);
    }

    private McpToolResult invokeTool(String name, JsonNode args, OrchestrationLease lease) {
        return switch (name) {
            case "list_role_agents" -> appService.listRoleAgents(lease);
            case "spawn_role_agent" -> appService.spawnRoleAgent(lease, toSpawnCommand(args));
            case "wait_delegations" -> appService.waitDelegations(
                    lease, readStringList(args, "delegation_ids"),
                    args.path("mode").asText("ALL"),
                    args.path("timeout_seconds").asInt(
                            DelegationRuntimeCoordinator.DEFAULT_WAIT_TIMEOUT_SECONDS));
            case "get_delegation_detail" -> appService.getDelegationDetail(
                    lease, textOrNull(args, "delegation_id"),
                    textOrNull(args, "repo_rel_path"), textOrNull(args, "file_path"));
            case "stop_delegation" -> appService.stopDelegation(lease, textOrNull(args, "delegation_id"));
            case "integrate_delegation" -> appService.integrateDelegation(
                    lease, textOrNull(args, "delegation_id"), textOrNull(args, "strategy"));
            case "cleanup_delegation_worktree" -> appService.cleanupDelegationWorktree(
                    lease, textOrNull(args, "delegation_id"));
            default -> McpToolResult.error("UNKNOWN_TOOL", "Unknown tool: " + name);
        };
    }

    private SpawnDelegationCommand toSpawnCommand(JsonNode args) {
        return SpawnDelegationCommand.builder()
                .mentionName(textOrNull(args, "mention_name"))
                .taskPrompt(textOrNull(args, "task_prompt"))
                .targetRepos(readStringList(args, "target_repos"))
                .includeDirtyBaseline(args.path("include_dirty_baseline").asBoolean(false))
                .resumeDelegationId(textOrNull(args, "resume_delegation_id"))
                .clientRequestId(textOrNull(args, "client_request_id"))
                .build();
    }

    private Map<String, Object> initializePayload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("protocolVersion", PROTOCOL_VERSION);
        payload.put("capabilities", Map.of("tools", Map.of()));
        payload.put("serverInfo", Map.of("name", "agent_orchestrator", "version", "1.0.0"));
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
        if (idNode.isNumber()) {
            return idNode.numberValue();
        }
        return idNode.asText();
    }

    private String textOrNull(JsonNode node, String field) {
        JsonNode val = node.get(field);
        return (val == null || val.isNull() || !val.isTextual()) ? null : val.asText();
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
            return MAPPER.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            return "{\"errorCode\":\"SERIALIZATION_FAILED\"}";
        }
    }
}
