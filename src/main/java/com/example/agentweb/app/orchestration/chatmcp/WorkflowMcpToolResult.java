package com.example.agentweb.app.orchestration.chatmcp;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 并行任务对话 MCP 工具统一返回结构。
 *
 * @param error   是否为错误结果
 * @param payload 序列化给模型的 JSON 对象
 * @author zhourui
 * @since 2026-12-21
 */
public record WorkflowMcpToolResult(boolean error, Map<String, Object> payload) {

    /**
     * 构造成功结果。
     *
     * @param payload 成功载荷
     * @return 成功结果
     */
    public static WorkflowMcpToolResult ok(Map<String, Object> payload) {
        return new WorkflowMcpToolResult(false, payload == null ? Map.of() : payload);
    }

    /**
     * 构造结构化错误结果。
     *
     * @param code    错误码
     * @param message 错误说明
     * @return 错误结果
     */
    public static WorkflowMcpToolResult error(String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", code);
        body.put("message", message == null ? "" : message);
        return new WorkflowMcpToolResult(true, body);
    }
}
