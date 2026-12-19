package com.example.agentweb.infra.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Antigravity CLI ({@code agy --output-format stream-json}) 事件归一化器。
 *
 * <p>将 Antigravity 原始 NDJSON 事件映射为前端约定的聊天流事件契约
 * （与 {@link CodexEventNormalizer} 输出保持一致）。</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
public class AntigravityEventNormalizer {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final double MILLIS_PER_SECOND = 1000.0d;

    private static final String EVENT_INIT = "init";
    private static final String EVENT_STEP_UPDATE = "step_update";
    private static final String EVENT_RESULT = "result";

    private static final String STEP_AGENT_RESPONSE = "agent_response";
    private static final String STEP_TOOL = "tool";

    private static final String STATE_ACTIVE = "ACTIVE";
    private static final String STATE_DONE = "DONE";

    private static final String STATUS_SUCCESS = "SUCCESS";
    private static final String FALLBACK_FAILURE_MESSAGE = "Antigravity 任务失败";

    /**
     * 将单行 Antigravity stream-json NDJSON 事件归一化为 0..N 条前端事件。
     *
     * @param agyLine 原始 stdout JSON 行
     * @return 归一化后的事件 JSON 列表
     */
    public List<String> normalize(String agyLine) {
        if (agyLine == null || agyLine.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            JsonNode node = MAPPER.readTree(agyLine);
            if (node == null || !node.isObject()) {
                return Collections.emptyList();
            }
            String event = readText(node, "event");
            return dispatch(event, node);
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
    }

    private List<String> dispatch(String event, JsonNode node) {
        if (event == null) {
            return Collections.emptyList();
        }
        switch (event) {
            case EVENT_INIT:
                return mapInit(node);
            case EVENT_STEP_UPDATE:
                return mapStepUpdate(node);
            case EVENT_RESULT:
                return mapResult(node);
            default:
                return Collections.emptyList();
        }
    }

    private List<String> mapInit(JsonNode node) {
        String conversationId = readText(node, "conversation_id");
        if (conversationId == null || conversationId.isEmpty()) {
            return Collections.emptyList();
        }
        ObjectNode out = MAPPER.createObjectNode();
        out.put("type", "system");
        out.put("subtype", "init");
        out.put("session_id", conversationId);
        return Collections.singletonList(out.toString());
    }

    private List<String> mapStepUpdate(JsonNode node) {
        JsonNode step = node.get("step_update");
        if (step == null || !step.isObject()) {
            return Collections.emptyList();
        }
        String stepType = readText(step, "step_type");
        if (STEP_AGENT_RESPONSE.equals(stepType)) {
            return mapAgentResponse(step);
        }
        if (STEP_TOOL.equals(stepType)) {
            return mapToolStep(step);
        }
        return Collections.emptyList();
    }

    private List<String> mapAgentResponse(JsonNode step) {
        String textDelta = readText(step, "text_delta");
        if (textDelta == null || textDelta.isEmpty()) {
            return Collections.emptyList();
        }
        return Collections.singletonList(textDeltaEvent(textDelta));
    }

    private List<String> mapToolStep(JsonNode step) {
        String state = readText(step, "state");
        JsonNode toolInfo = step.get("tool_info");
        String callId = resolveCallId(step, toolInfo);
        String toolName = resolveToolName(step, toolInfo);

        if (STATE_ACTIVE.equals(state)) {
            return mapToolActive(callId, toolName, toolInfo);
        }
        if (STATE_DONE.equals(state)) {
            return mapToolDone(step, callId, toolName, toolInfo);
        }
        return Collections.emptyList();
    }

    private List<String> mapToolActive(String callId, String toolName, JsonNode toolInfo) {
        List<String> out = new ArrayList<String>(2);
        out.add(toolUseStart(callId, toolName));
        if (toolInfo != null && toolInfo.isObject()) {
            JsonNode parameters = toolInfo.get("parameters");
            if (parameters != null && !parameters.isNull()
                    && (!parameters.isObject() || !parameters.isEmpty())) {
                out.add(toolInputDelta(serializeNode(parameters)));
            }
        }
        return out;
    }

    private List<String> mapToolDone(JsonNode step, String callId,
                                     String toolName, JsonNode toolInfo) {
        JsonNode errorNode = toolInfo != null && toolInfo.isObject()
                ? toolInfo.get("error") : null;
        boolean isError = errorNode != null && !errorNode.isNull();
        String content = isError ? extractErrorMessage(errorNode) : extractOutput(toolInfo);

        ObjectNode out = MAPPER.createObjectNode();
        out.put("type", "user");
        ObjectNode message = MAPPER.createObjectNode();
        ObjectNode block = MAPPER.createObjectNode();
        block.put("type", "tool_result");
        block.put("tool_use_id", callId);
        block.put("name", toolName);
        block.put("content", content);
        block.put("is_error", isError);
        block.put("status", isError ? "FAILED" : "SUCCEEDED");
        Long durationMs = extractDurationMs(step);
        if (durationMs != null) {
            block.put("durationMs", durationMs.longValue());
        }
        message.set("content", MAPPER.createArrayNode().add(block));
        out.set("message", message);
        return Collections.singletonList(out.toString());
    }

    private List<String> mapResult(JsonNode node) {
        JsonNode result = node.get("result");
        JsonNode resultObj = result != null && result.isObject() ? result : null;
        String status = readText(resultObj, "status");
        if (STATUS_SUCCESS.equalsIgnoreCase(status)) {
            return mapResultSuccess(resultObj);
        }
        return mapResultError(resultObj);
    }

    private List<String> mapResultSuccess(JsonNode resultObj) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("type", "result");
        out.put("subtype", "success");
        String response = readText(resultObj, "response");
        if (response != null && !response.isEmpty()) {
            out.put("result", response);
        }
        JsonNode usage = resultObj.get("usage");
        if (usage != null && !usage.isNull()) {
            out.set("usage", usage);
        }
        return Collections.singletonList(out.toString());
    }

    private List<String> mapResultError(JsonNode resultObj) {
        String message = readText(resultObj, "error");
        if (message == null || message.trim().isEmpty()) {
            message = FALLBACK_FAILURE_MESSAGE;
        }
        ObjectNode out = MAPPER.createObjectNode();
        out.put("type", "result");
        out.put("subtype", "error");
        ObjectNode errOut = MAPPER.createObjectNode();
        errOut.put("message", message);
        out.set("error", errOut);
        out.put("result", message);
        return Collections.singletonList(out.toString());
    }

    private String resolveCallId(JsonNode step, JsonNode toolInfo) {
        if (toolInfo != null && toolInfo.isObject()) {
            String id = readText(toolInfo, "id");
            if (id != null && !id.isEmpty()) {
                return id;
            }
        }
        JsonNode stepIndex = step.get("step_index");
        if (stepIndex != null && stepIndex.canConvertToLong()) {
            return "step-" + stepIndex.asLong();
        }
        return "step-tool";
    }

    private String resolveToolName(JsonNode step, JsonNode toolInfo) {
        String name = readText(step, "tool_name");
        if (name != null && !name.isEmpty()) {
            return name;
        }
        if (toolInfo != null && toolInfo.isObject()) {
            String infoName = readText(toolInfo, "name");
            if (infoName != null && !infoName.isEmpty()) {
                return infoName;
            }
        }
        return "tool";
    }

    private String extractErrorMessage(JsonNode errorNode) {
        if (errorNode.isObject()) {
            String message = readText(errorNode, "message");
            if (message != null && !message.isEmpty()) {
                return message;
            }
        } else if (errorNode.isTextual()) {
            return errorNode.asText();
        }
        return errorNode.toString();
    }

    private String extractOutput(JsonNode toolInfo) {
        if (toolInfo == null || !toolInfo.isObject()) {
            return "";
        }
        JsonNode output = toolInfo.get("output");
        if (output == null || output.isNull()) {
            return "";
        }
        return output.isTextual() ? output.asText() : serializeNode(output);
    }

    private Long extractDurationMs(JsonNode step) {
        JsonNode duration = step.get("duration_seconds");
        if (duration == null || !duration.isNumber()) {
            return null;
        }
        double seconds = duration.asDouble();
        if (Double.isNaN(seconds) || Double.isInfinite(seconds) || seconds < 0.0d) {
            return null;
        }
        return Long.valueOf(Math.round(seconds * MILLIS_PER_SECOND));
    }

    private String serializeNode(JsonNode node) {
        try {
            return MAPPER.writeValueAsString(node);
        } catch (Exception ignored) {
            return node.toString();
        }
    }

    private String textDeltaEvent(String text) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("type", "stream_event");
        ObjectNode evt = MAPPER.createObjectNode();
        evt.put("type", "content_block_delta");
        ObjectNode delta = MAPPER.createObjectNode();
        delta.put("type", "text_delta");
        delta.put("text", text);
        evt.set("delta", delta);
        out.set("event", evt);
        return out.toString();
    }

    private String toolUseStart(String callId, String toolName) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("type", "stream_event");
        ObjectNode evt = MAPPER.createObjectNode();
        evt.put("type", "content_block_start");
        ObjectNode block = MAPPER.createObjectNode();
        block.put("type", "tool_use");
        block.put("id", callId);
        block.put("name", toolName);
        block.set("input", MAPPER.createObjectNode());
        evt.set("content_block", block);
        out.set("event", evt);
        return out.toString();
    }

    private String toolInputDelta(String partialJson) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("type", "stream_event");
        ObjectNode evt = MAPPER.createObjectNode();
        evt.put("type", "content_block_delta");
        ObjectNode delta = MAPPER.createObjectNode();
        delta.put("type", "input_json_delta");
        delta.put("partial_json", partialJson);
        evt.set("delta", delta);
        out.set("event", evt);
        return out.toString();
    }

    private String readText(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }
}
