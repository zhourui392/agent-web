package com.example.agentweb.infra.cli;

import com.example.agentweb.app.chatrun.ToolInvocationEvent;
import com.example.agentweb.app.chatrun.ToolInvocationEventExtractor;
import com.example.agentweb.domain.chatrun.ToolInvocationKind;
import com.example.agentweb.domain.shared.AgentType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class JsonToolInvocationEventExtractor implements ToolInvocationEventExtractor {

    private final ObjectMapper mapper;
    private final ThreadLocal<java.util.Map<Integer, String>> nativeCallsByBlock =
            new ThreadLocal<java.util.Map<Integer, String>>() {
                @Override
                protected java.util.Map<Integer, String> initialValue() {
                    return new java.util.HashMap<Integer, String>();
                }
            };
    private final ThreadLocal<Set<String>> antigravityStartedCalls =
            ThreadLocal.withInitial(HashSet::new);

    public JsonToolInvocationEventExtractor(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<ToolInvocationEvent> extract(AgentType provider, String rawLine) {
        if (provider == null || provider.isHistoricalOnly()) {
            return Collections.emptyList();
        }
        try {
            JsonNode root = mapper.readTree(rawLine);
            if (provider == AgentType.CODEX) {
                return codex(root);
            }
            if (provider == AgentType.ANTIGRAVITY) {
                return antigravity(root);
            }
            return nativeEvents(root);
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
    }

    private List<ToolInvocationEvent> nativeEvents(JsonNode root) throws Exception {
        List<ToolInvocationEvent> events = new ArrayList<ToolInvocationEvent>();
        if ("stream_event".equals(root.path("type").asText())) {
            JsonNode event = root.path("event");
            if ("content_block_start".equals(event.path("type").asText())
                    && "tool_use".equals(event.path("content_block").path("type").asText())) {
                JsonNode block = event.path("content_block");
                String id = block.path("id").asText();
                String name = block.path("name").asText();
                nativeCallsByBlock.get().put(event.path("index").asInt(-1), id);
                ToolInvocationKind kind = "Skill".equals(name)
                        ? ToolInvocationKind.SKILL : ToolInvocationKind.TOOL_USE;
                events.add(new ToolInvocationEvent.Started(id, kind, name, "tool_use",
                        initialInputJson(block)));
            } else if ("content_block_delta".equals(event.path("type").asText())
                    && "input_json_delta".equals(event.path("delta").path("type").asText())) {
                String id = event.path("delta").path("tool_use_id").asText("");
                if (id.isBlank()) {
                    id = nativeCallsByBlock.get().get(event.path("index").asInt(-1));
                }
                if (id != null) {
                    events.add(new ToolInvocationEvent.InputDelta(id,
                            event.path("delta").path("partial_json").asText("")));
                }
            }
        } else if ("user".equals(root.path("type").asText())) {
            for (JsonNode block : root.path("message").path("content")) {
                if ("tool_result".equals(block.path("type").asText())) {
                    JsonNode content = block.path("content");
                    String output = content.isTextual() ? content.asText() : mapper.writeValueAsString(content);
                    events.add(new ToolInvocationEvent.Completed(block.path("tool_use_id").asText(), output,
                            block.path("is_error").asBoolean(false), null, null));
                }
            }
        }
        return events;
    }

    private String initialInputJson(JsonNode block) throws Exception {
        JsonNode input = block.get("input");
        return input == null || input.isNull() ? "{}" : mapper.writeValueAsString(input);
    }

    private List<ToolInvocationEvent> antigravity(JsonNode root) throws Exception {
        if (root == null || !root.isObject()) {
            return Collections.emptyList();
        }
        String event = root.path("event").asText("");
        if ("result".equals(event)) {
            antigravityStartedCalls.get().clear();
            return Collections.emptyList();
        }
        if (!"step_update".equals(event)) {
            return Collections.emptyList();
        }
        JsonNode step = root.path("step_update");
        if (!"tool".equals(step.path("step_type").asText(""))) {
            return Collections.emptyList();
        }
        return extractAntigravityTool(step);
    }

    private List<ToolInvocationEvent> extractAntigravityTool(JsonNode step) throws Exception {
        JsonNode toolInfo = step.path("tool_info");
        String callId = antigravityCallId(step, toolInfo);
        String rawToolName = antigravityToolName(step, toolInfo);
        boolean isCommand = "run_command".equals(rawToolName);
        ToolInvocationKind kind = isCommand
                ? ToolInvocationKind.COMMAND_EXECUTION : ToolInvocationKind.TOOL_USE;
        String storedToolName = isCommand ? null : rawToolName;
        String itemType = isCommand ? "command_execution" : "tool_use";
        String inputJson = antigravityInputJson(toolInfo, isCommand);
        String state = step.path("state").asText("");

        if ("ACTIVE".equals(state)) {
            antigravityStartedCalls.get().add(callId);
            return Collections.singletonList(new ToolInvocationEvent.Started(
                    callId, kind, storedToolName, itemType, inputJson));
        }
        if ("DONE".equals(state)) {
            return antigravityDoneEvents(callId, kind, storedToolName, itemType, inputJson, toolInfo);
        }
        return Collections.emptyList();
    }

    private List<ToolInvocationEvent> antigravityDoneEvents(
            String callId, ToolInvocationKind kind, String storedToolName,
            String itemType, String inputJson, JsonNode toolInfo) throws Exception {
        List<ToolInvocationEvent> events = new ArrayList<ToolInvocationEvent>(2);
        if (!antigravityStartedCalls.get().remove(callId)) {
            events.add(new ToolInvocationEvent.Started(
                    callId, kind, storedToolName, itemType, inputJson));
        }
        JsonNode errorNode = toolInfo.get("error");
        boolean isError = errorNode != null && !errorNode.isNull();
        String outputText = antigravityOutputText(toolInfo, errorNode, isError);
        String providerStatus = isError ? "failed" : "completed";
        events.add(new ToolInvocationEvent.Completed(
                callId, outputText, isError, null, providerStatus));
        return events;
    }

    private String antigravityCallId(JsonNode step, JsonNode toolInfo) {
        String id = toolInfo.path("id").asText("");
        if (!id.isEmpty()) {
            return id;
        }
        return step.has("step_index") ? "step-" + step.path("step_index").asLong() : "step-tool";
    }

    private String antigravityToolName(JsonNode step, JsonNode toolInfo) {
        String name = step.path("tool_name").asText("");
        if (!name.isEmpty()) {
            return name;
        }
        String infoName = toolInfo.path("name").asText("");
        return infoName.isEmpty() ? "tool" : infoName;
    }

    private String antigravityInputJson(JsonNode toolInfo, boolean isCommand) throws Exception {
        JsonNode parameters = toolInfo.get("parameters");
        if (parameters == null || parameters.isNull()) {
            return "{}";
        }
        if (isCommand) {
            String cmd = parameters.path("CommandLine").asText("");
            if (cmd.isEmpty()) {
                cmd = parameters.path("command").asText("");
            }
            if (!cmd.isEmpty()) {
                return mapper.writeValueAsString(Collections.singletonMap("command", cmd));
            }
        }
        return mapper.writeValueAsString(parameters);
    }

    private String antigravityOutputText(JsonNode toolInfo, JsonNode errorNode,
                                         boolean isError) throws Exception {
        if (isError) {
            String message = errorNode.path("message").asText("");
            if (!message.isEmpty()) {
                return message;
            }
            return errorNode.isTextual() ? errorNode.asText() : mapper.writeValueAsString(errorNode);
        }
        JsonNode output = toolInfo.get("output");
        if (output == null || output.isNull()) {
            return "";
        }
        return output.isTextual() ? output.asText() : mapper.writeValueAsString(output);
    }

    private List<ToolInvocationEvent> codex(JsonNode root) throws Exception {
        String type = root.path("type").asText();
        JsonNode item = root.path("item");
        if (!"command_execution".equals(item.path("type").asText())) {
            return Collections.emptyList();
        }
        String id = item.path("id").asText();
        if ("item.started".equals(type)) {
            String input = mapper.writeValueAsString(Collections.singletonMap("command",
                    item.path("command").asText("")));
            return Collections.<ToolInvocationEvent>singletonList(new ToolInvocationEvent.Started(id,
                    ToolInvocationKind.COMMAND_EXECUTION, null, "command_execution", input));
        }
        if ("item.completed".equals(type)) {
            Integer exitCode = item.hasNonNull("exit_code") ? item.path("exit_code").asInt() : null;
            String status = item.hasNonNull("status") ? item.path("status").asText() : null;
            boolean error = (exitCode != null && exitCode.intValue() != 0) || "failed".equals(status);
            return Collections.<ToolInvocationEvent>singletonList(new ToolInvocationEvent.Completed(id,
                    item.path("aggregated_output").asText(""), error, exitCode, status));
        }
        return Collections.emptyList();
    }
}
