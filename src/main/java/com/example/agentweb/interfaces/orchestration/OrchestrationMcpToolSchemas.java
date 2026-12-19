package com.example.agentweb.interfaces.orchestration;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON Schema tool definitions exposed by {@code /internal/mcp/orchestration}.
 *
 * @author zhourui
 * @since 2026-12-19
 */
final class OrchestrationMcpToolSchemas {

    private OrchestrationMcpToolSchemas() {
    }

    static List<Map<String, Object>> allTools() {
        return List.of(
                tool("list_role_agents",
                        "List authorized role agents available for dynamic delegation and remaining budget.",
                        schema(Map.of(), List.of())),
                tool("spawn_role_agent",
                        "Spawn a role agent delegation (read-only or isolated Git worktree write).",
                        spawnSchema()),
                tool("wait_delegations",
                        "Wait until ANY or ALL specified delegations reach a terminal state or timeout.",
                        waitSchema()),
                tool("get_delegation_detail",
                        "Read full output, worktree metadata, and optional unified diff for a delegation.",
                        detailSchema()),
                tool("stop_delegation",
                        "Stop a single running delegation without stopping the parent run.",
                        idOnlySchema()),
                tool("integrate_delegation",
                        "Preflight conflicts and serially merge a delegation branch locally (never pushes).",
                        integrateSchema()),
                tool("cleanup_delegation_worktree",
                        "Safely remove a delegation worktree and its private wt-del/ branch.",
                        idOnlySchema()));
    }

    private static Map<String, Object> spawnSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("mention_name", prop("string", "Authorized role mention name"));
        props.put("task_prompt", prop("string", "Custom task instructions for the role agent"));
        props.put("target_repos", Map.of("type", "array", "items", Map.of("type", "string"),
                "description", "Optional relative repository paths for multi-repo workspaces"));
        props.put("include_dirty_baseline", prop("boolean",
                "If true, snapshot tracked dirty changes via git stash create without modifying main tree"));
        props.put("resume_delegation_id", prop("string",
                "Optional terminal delegation ID to resume with its original worktree and session"));
        props.put("client_request_id", prop("string", "Optional idempotency key within the parent run"));
        return schema(props, List.of("mention_name", "task_prompt"));
    }

    private static Map<String, Object> waitSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("delegation_ids", Map.of("type", "array", "items", Map.of("type", "string"),
                "description", "Delegation IDs to wait for"));
        props.put("mode", prop("string", "ANY or ALL (default ALL)"));
        props.put("timeout_seconds", prop("integer", "Wait timeout in seconds (default 45, max 120)"));
        return schema(props, List.of("delegation_ids"));
    }

    private static Map<String, Object> detailSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("delegation_id", prop("string", "Delegation ID"));
        props.put("repo_rel_path", prop("string", "Optional relative repository path for diff"));
        props.put("file_path", prop("string", "Optional relative file path filter"));
        return schema(props, List.of("delegation_id"));
    }

    private static Map<String, Object> integrateSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("delegation_id", prop("string", "Delegation ID"));
        props.put("strategy", prop("string", "MERGE_NO_FF (default) or SQUASH_COMMIT"));
        return schema(props, List.of("delegation_id"));
    }

    private static Map<String, Object> idOnlySchema() {
        return schema(Map.of("delegation_id", prop("string", "Delegation ID")), List.of("delegation_id"));
    }

    private static Map<String, Object> tool(String name, String description, Map<String, Object> inputSchema) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", name);
        item.put("description", description);
        item.put("inputSchema", inputSchema);
        return item;
    }

    private static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("type", "object");
        obj.put("properties", properties);
        if (!required.isEmpty()) {
            obj.put("required", required);
        }
        return obj;
    }

    private static Map<String, Object> prop(String type, String description) {
        return Map.of("type", type, "description", description);
    }
}
