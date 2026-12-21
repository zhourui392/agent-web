package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.RuntimeEvent;
import com.example.agentweb.app.runtime.port.RuntimeEventType;
import com.example.agentweb.app.runtime.port.RuntimeSemanticEvent;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.domain.runtime.RuntimeCommandClass;
import com.example.agentweb.domain.runtime.RuntimeCommandPolicy;
import com.example.agentweb.infra.runtime.RuntimeEventDecoder.DecodedEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Decodes Antigravity CLI NDJSON events into bounded public {@link RuntimeEvent}
 * instances. Extracted from {@link RuntimeEventDecoder} to keep both decoders concise.
 *
 * @author zhourui
 * @since 2026-12-19
 */
final class AntigravityRuntimeEventDecoder {

    private static final String AGY_EVENT_INIT = "init";
    private static final String AGY_EVENT_STEP_UPDATE = "step_update";
    private static final String AGY_EVENT_RESULT = "result";
    private static final String AGY_STEP_AGENT_RESPONSE = "agent_response";
    private static final String AGY_STEP_TOOL = "tool";
    private static final String AGY_TOOL_RUN_COMMAND = "run_command";
    private static final String AGY_STATE_ACTIVE = "ACTIVE";
    private static final String AGY_STATE_DONE = "DONE";
    private static final int MAX_IDENTIFIER_LENGTH = 256;
    private static final double MILLIS_PER_SECOND = 1000.0d;
    private static final Pattern SAFE_EVENT_TYPE = Pattern.compile("[A-Za-z0-9_.-]{1,80}");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RuntimeOutputRedactor outputRedactor;
    private final RuntimeCommandPolicy commandPolicy;
    private final Set<String> streamedTextExecutions = ConcurrentHashMap.newKeySet();

    AntigravityRuntimeEventDecoder(RuntimeOutputRedactor outputRedactor,
                                   RuntimeCommandPolicy commandPolicy) {
        this.outputRedactor = outputRedactor;
        this.commandPolicy = commandPolicy;
    }

    DecodedEvent decode(String executionId,
                        long sequence,
                        String providerLine,
                        RuntimeCapabilityMaterialization capabilities,
                        WorkspaceLayout workspaceLayout) {
        JsonNode root = parseObject(providerLine);
        String event = safeTextField(root, "event");
        if (AGY_EVENT_INIT.equals(event)) {
            String conversationId = textual(root.get("conversation_id"));
            List<RuntimeSemanticEvent> semantics = isSafeIdentifier(conversationId)
                    ? Collections.singletonList(RuntimeSemanticEvent.providerSession(conversationId.trim()))
                    : Collections.emptyList();
            return DecodedEvent.of(new RuntimeEvent(
                    executionId, sequence, RuntimeEventType.OUTPUT, AGY_EVENT_INIT, null, semantics),
                    AGY_EVENT_INIT, false);
        }
        if (AGY_EVENT_STEP_UPDATE.equals(event)) {
            return decodeStepUpdate(
                    executionId, sequence, root.get("step_update"), capabilities, workspaceLayout);
        }
        if (AGY_EVENT_RESULT.equals(event)) {
            return decodeResult(executionId, sequence, root.get("result"), capabilities);
        }
        return DecodedEvent.skipped();
    }

    void releaseExecution(String executionId) {
        if (executionId != null) {
            streamedTextExecutions.remove(executionId);
        }
    }

    private DecodedEvent decodeStepUpdate(String executionId,
                                          long sequence,
                                          JsonNode step,
                                          RuntimeCapabilityMaterialization capabilities,
                                          WorkspaceLayout workspaceLayout) {
        if (step == null || !step.isObject()) {
            return DecodedEvent.skipped();
        }
        String stepType = textual(step.get("step_type"));
        if (AGY_STEP_AGENT_RESPONSE.equals(stepType)) {
            return decodeAgentResponse(executionId, sequence, step, capabilities);
        }
        if (AGY_STEP_TOOL.equals(stepType)) {
            return decodeToolStep(executionId, sequence, step, capabilities, workspaceLayout);
        }
        return DecodedEvent.skipped();
    }

    private DecodedEvent decodeAgentResponse(String executionId,
                                             long sequence,
                                             JsonNode step,
                                             RuntimeCapabilityMaterialization capabilities) {
        String textDelta = textual(step.get("text_delta"));
        if (textDelta == null || textDelta.isEmpty()) {
            return DecodedEvent.skipped();
        }
        String safeDelta = redactAndBoundText(textDelta, capabilities);
        if (safeDelta.isEmpty()) {
            return DecodedEvent.skipped();
        }
        streamedTextExecutions.add(executionId);
        if (safeDelta.trim().isEmpty()) {
            return DecodedEvent.of(new RuntimeEvent(
                    executionId, sequence, RuntimeEventType.OUTPUT,
                    AGY_EVENT_STEP_UPDATE, null,
                    Collections.singletonList(RuntimeSemanticEvent.agentChunk(safeDelta))),
                    AGY_EVENT_STEP_UPDATE, false);
        }
        return DecodedEvent.of(new RuntimeEvent(
                executionId, sequence, RuntimeEventType.OUTPUT, AGY_EVENT_STEP_UPDATE, safeDelta),
                AGY_EVENT_STEP_UPDATE, false);
    }

    private DecodedEvent decodeToolStep(String executionId,
                                        long sequence,
                                        JsonNode step,
                                        RuntimeCapabilityMaterialization capabilities,
                                        WorkspaceLayout workspaceLayout) {
        String state = textual(step.get("state"));
        JsonNode toolInfo = step.get("tool_info");
        String toolName = identifierOrFallback(
                textual(step.get("tool_name")),
                toolInfo == null ? null : textual(toolInfo.get("name")),
                "tool");
        String callId = identifierOrFallback(
                toolInfo == null ? null : textual(toolInfo.get("id")),
                step.has("step_index") ? "step-" + step.path("step_index").asLong() : null,
                "step-tool");
        ToolStepMeta meta = new ToolStepMeta(toolName, callId, toolInfo, capabilities, workspaceLayout);
        List<RuntimeSemanticEvent> events;
        if (AGY_STATE_ACTIVE.equals(state)) {
            events = toolStartedEvents(meta);
        } else if (AGY_STATE_DONE.equals(state)) {
            events = toolFinishedEvents(step, meta);
        } else {
            return DecodedEvent.skipped();
        }
        return DecodedEvent.of(new RuntimeEvent(
                executionId, sequence, RuntimeEventType.OUTPUT, AGY_EVENT_STEP_UPDATE, null, events),
                AGY_EVENT_STEP_UPDATE, false);
    }

    private List<RuntimeSemanticEvent> toolStartedEvents(ToolStepMeta meta) {
        List<RuntimeSemanticEvent> events = new ArrayList<>();
        String rawInput = extractToolInput(meta.toolName(), meta.toolInfo());
        if (rawInput == null || rawInput.isEmpty()) {
            events.add(RuntimeSemanticEvent.toolStarted(meta.toolName(), meta.callId(), "RUNNING"));
        } else {
            events.add(RuntimeSemanticEvent.toolStarted(
                    meta.toolName(), meta.callId(), "RUNNING",
                    safeCommandContent(rawInput, meta.capabilities())));
        }
        appendCommandProgressIfRunCommand(events, meta, rawInput, true, false);
        return events;
    }

    private List<RuntimeSemanticEvent> toolFinishedEvents(JsonNode step, ToolStepMeta meta) {
        List<RuntimeSemanticEvent> events = new ArrayList<>();
        JsonNode errorNode = meta.toolInfo() != null && meta.toolInfo().isObject()
                ? meta.toolInfo().get("error") : null;
        boolean isError = errorNode != null && !errorNode.isNull();
        String status = isError ? "FAILED" : "SUCCEEDED";
        String rawOutput = extractToolOutput(meta.toolInfo(), errorNode, isError);
        RuntimeSemanticEvent finished = RuntimeSemanticEvent.toolFinished(
                meta.toolName(), meta.callId(), status, safeRawOutput(rawOutput, meta.capabilities()));
        Long durationMs = extractDurationMs(step);
        if (durationMs != null && durationMs <= RuntimeSemanticEvent.MAX_TOOL_DURATION_MILLIS) {
            finished = finished.withDurationMs(durationMs);
        }
        events.add(finished);
        String rawCommand = extractToolInput(meta.toolName(), meta.toolInfo());
        appendCommandProgressIfRunCommand(events, meta, rawCommand, false, isError);
        return events;
    }

    private void appendCommandProgressIfRunCommand(List<RuntimeSemanticEvent> events,
                                                   ToolStepMeta meta,
                                                   String rawCommand,
                                                   boolean started,
                                                   boolean isError) {
        if (!AGY_TOOL_RUN_COMMAND.equals(meta.toolName())
                || rawCommand == null || rawCommand.isEmpty()
                || meta.workspaceLayout() == null) {
            return;
        }
        String repoKey = new RuntimeRepositoryPathResolver(meta.workspaceLayout())
                .repositoryKeyForWorkingDirectory(
                        meta.workspaceLayout().getPrimaryRepositoryRoot().toString());
        RuntimeCommandClass commandClass = commandPolicy.assess(rawCommand).getCommandClass();
        if (started) {
            events.add(RuntimeSemanticEvent.commandStarted(repoKey, commandClass.name()));
            addProgress(events, repoKey, commandClass, "RUNNING", "命令已启动");
        } else {
            events.add(RuntimeSemanticEvent.commandFinished(
                    repoKey, commandClass.name(), null, isError ? "FAILED" : "SUCCEEDED"));
            addProgress(events, repoKey, commandClass,
                    isError ? "FAILED" : "PASSED", isError ? "命令执行失败" : "命令已完成");
        }
    }

    private DecodedEvent decodeResult(String executionId,
                                      long sequence,
                                      JsonNode resultNode,
                                      RuntimeCapabilityMaterialization capabilities) {
        boolean alreadyStreamed = streamedTextExecutions.remove(executionId);
        String status = resultNode != null && resultNode.isObject()
                ? textual(resultNode.get("status")) : null;
        if ("SUCCESS".equalsIgnoreCase(status)) {
            return decodeSuccessResult(executionId, sequence, resultNode, capabilities, alreadyStreamed);
        }
        return DecodedEvent.of(new RuntimeEvent(
                executionId, sequence, RuntimeEventType.DIAGNOSTIC, AGY_EVENT_RESULT),
                AGY_EVENT_RESULT, true);
    }

    private DecodedEvent decodeSuccessResult(String executionId,
                                             long sequence,
                                             JsonNode resultNode,
                                             RuntimeCapabilityMaterialization capabilities,
                                             boolean alreadyStreamed) {
        String response = resultNode == null ? null : textual(resultNode.get("response"));
        String fallback = (!alreadyStreamed && response != null && !response.trim().isEmpty())
                ? redactAndBoundText(response, capabilities) : null;
        if (fallback != null && fallback.trim().isEmpty()) {
            fallback = null;
        }
        if (!alreadyStreamed && fallback == null) {
            String deniedSummary = extractDeniedActionsSummary(resultNode);
            if (deniedSummary != null) {
                return DecodedEvent.of(new RuntimeEvent(
                        executionId, sequence, RuntimeEventType.DIAGNOSTIC, deniedSummary),
                        AGY_EVENT_RESULT, true);
            }
        }
        return DecodedEvent.of(new RuntimeEvent(
                executionId, sequence, RuntimeEventType.OUTPUT, AGY_EVENT_RESULT, fallback),
                AGY_EVENT_RESULT, false);
    }

    private String extractDeniedActionsSummary(JsonNode resultNode) {
        JsonNode denied = (resultNode != null && resultNode.isObject())
                ? resultNode.get("denied_actions") : null;
        if (denied == null || !denied.isArray() || denied.isEmpty()) {
            return null;
        }
        List<String> names = new ArrayList<>();
        for (JsonNode item : denied) {
            String name = readDeniedActionName(item);
            if (name != null) {
                names.add(name);
            }
        }
        return names.isEmpty()
                ? "Antigravity headless permission denied"
                : "Antigravity headless permission denied: " + String.join(", ", names);
    }

    private String readDeniedActionName(JsonNode item) {
        if (item == null || !item.isObject()) {
            return null;
        }
        String display = textual(item.get("display_name"));
        if (display != null && !display.isBlank()) {
            return display.trim();
        }
        String action = textual(item.get("action"));
        return (action != null && !action.isBlank()) ? action.trim() : null;
    }

    private void addProgress(List<RuntimeSemanticEvent> events,
                             String repositoryKey,
                             RuntimeCommandClass commandClass,
                             String status,
                             String summary) {
        if (commandClass == RuntimeCommandClass.TEST) {
            events.add(RuntimeSemanticEvent.testProgress(
                    repositoryKey, "runtime-test-command", status, summary));
        } else if (commandClass == RuntimeCommandClass.BUILD) {
            events.add(RuntimeSemanticEvent.testProgress(
                    repositoryKey, "runtime-build-command", status, summary));
        } else if (commandClass == RuntimeCommandClass.LINT) {
            events.add(RuntimeSemanticEvent.testProgress(
                    repositoryKey, "runtime-lint-command", status, summary));
        }
    }

    private String safeTextField(JsonNode root, String fieldName) {
        JsonNode value = root == null ? null : root.get(fieldName);
        if (value != null && value.isTextual()
                && SAFE_EVENT_TYPE.matcher(value.asText()).matches()) {
            return value.asText();
        }
        return "";
    }

    private String redactAndBoundText(String raw, RuntimeCapabilityMaterialization capabilities) {
        String safe = capabilities == null ? raw : capabilities.redact(raw, outputRedactor);
        return outputRedactor.boundEvidenceLine(safe, RuntimeEvent.MAX_SAFE_PAYLOAD_LENGTH);
    }

    private String safeRawOutput(String output, RuntimeCapabilityMaterialization capabilities) {
        String source = output == null ? "" : output;
        String redacted = capabilities == null ? source : capabilities.redact(source, outputRedactor);
        return outputRedactor.sanitizeDisplayText(redacted);
    }

    private String safeCommandContent(String command, RuntimeCapabilityMaterialization capabilities) {
        String redacted = capabilities == null ? command : capabilities.redact(command, outputRedactor);
        return outputRedactor.boundEvidenceLine(
                outputRedactor.sanitizeDisplayText(redacted), RuntimeEvent.MAX_SAFE_PAYLOAD_LENGTH);
    }

    private String extractToolInput(String toolName, JsonNode toolInfo) {
        JsonNode parameters = extractParameters(toolInfo);
        if (parameters == null) {
            return null;
        }
        if (AGY_TOOL_RUN_COMMAND.equals(toolName)) {
            String cmd = extractCommandString(parameters);
            if (cmd != null) {
                return cmd;
            }
        }
        return parameters.isObject() && parameters.isEmpty() ? null : parameters.toString();
    }

    private JsonNode extractParameters(JsonNode toolInfo) {
        if (toolInfo == null || !toolInfo.isObject()) {
            return null;
        }
        JsonNode parameters = toolInfo.get("parameters");
        return parameters == null || parameters.isNull() ? null : parameters;
    }

    private String extractCommandString(JsonNode parameters) {
        if (!parameters.isObject()) {
            return null;
        }
        String cmd = textual(parameters.get("CommandLine"));
        if (cmd != null && !cmd.isEmpty()) {
            return cmd;
        }
        String fallback = textual(parameters.get("command"));
        return fallback != null && !fallback.isEmpty() ? fallback : null;
    }

    private String extractToolOutput(JsonNode toolInfo, JsonNode errorNode, boolean isError) {
        if (isError) {
            return extractErrorText(errorNode);
        }
        if (toolInfo == null || !toolInfo.isObject()) {
            return "";
        }
        JsonNode output = toolInfo.get("output");
        if (output == null || output.isNull()) {
            return "";
        }
        return output.isTextual() ? output.asText() : output.toString();
    }

    private String extractErrorText(JsonNode errorNode) {
        String message = errorNode.isObject() ? textual(errorNode.get("message")) : null;
        if (message != null && !message.isEmpty()) {
            return message;
        }
        return errorNode.isTextual() ? errorNode.asText() : errorNode.toString();
    }

    private Long extractDurationMs(JsonNode step) {
        JsonNode duration = step == null ? null : step.get("duration_seconds");
        if (duration == null || !duration.isNumber()) {
            return null;
        }
        double seconds = duration.asDouble();
        if (Double.isNaN(seconds) || Double.isInfinite(seconds) || seconds < 0.0d) {
            return null;
        }
        return Math.round(seconds * MILLIS_PER_SECOND);
    }

    private String identifierOrFallback(String primary, String secondary, String defaultValue) {
        String first = primary == null ? null : primary.trim();
        if (isSafeIdentifier(first)) {
            return first;
        }
        String second = secondary == null ? null : secondary.trim();
        if (isSafeIdentifier(second)) {
            return second;
        }
        return defaultValue;
    }

    private boolean isSafeIdentifier(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_IDENTIFIER_LENGTH) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    private JsonNode parseObject(String providerLine) {
        try {
            JsonNode root = MAPPER.readTree(providerLine);
            return root != null && root.isObject() ? root : null;
        } catch (IOException | RuntimeException failure) {
            return null;
        }
    }

    private String textual(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }

    /**
     * Tool step parsing context.
     *
     * @param toolName        resolved tool name
     * @param callId          tool call identifier
     * @param toolInfo        raw JSON tool_info node
     * @param capabilities    optional capability context for redaction
     * @param workspaceLayout optional workspace layout
     * @since 2026-12-19
     */
    private record ToolStepMeta(String toolName,
                                String callId,
                                JsonNode toolInfo,
                                RuntimeCapabilityMaterialization capabilities,
                                WorkspaceLayout workspaceLayout) {
    }
}
