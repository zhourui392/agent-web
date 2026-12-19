package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.RuntimeEvent;
import com.example.agentweb.app.runtime.port.RuntimeEventType;
import com.example.agentweb.app.runtime.port.RuntimeSemanticEvent;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.domain.runtime.RuntimeCommandAssessment;
import com.example.agentweb.domain.runtime.RuntimeCommandClass;
import com.example.agentweb.domain.runtime.RuntimeCommandPolicy;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.infra.cli.CliDialect;
import com.example.agentweb.infra.cli.CodexEventNormalizer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 将 Provider JSONL 输出解码为已脱敏、有界的公共 Runtime Event。
 *
 * <p>事件识别委托给 {@link CodexEventNormalizer}（与 Chat 路径复用同一套归一化逻辑），
 * 未识别事件直接跳过（返回 {@link DecodedEvent#skipped()}），不产生 RuntimeEvent。
 * Workbench 特有的 {@code file_change} / {@code mcp_tool_call} 语义在识别后额外提取。</p>
 *
 * @author alex
 * @since 2026-08-01
 */
public final class RuntimeEventDecoder {

    private static final String TURN_FAILED = "turn.failed";
    private static final String ITEM_STARTED = "item.started";
    private static final String ITEM_COMPLETED = "item.completed";
    private static final String MCP_TOOL_CALL = "mcp_tool_call";
    private static final String FILE_CHANGE = "file_change";
    private static final String AGY_EVENT_INIT = "init";
    private static final String AGY_EVENT_STEP_UPDATE = "step_update";
    private static final String AGY_EVENT_RESULT = "result";
    private static final String AGY_STEP_AGENT_RESPONSE = "agent_response";
    private static final String AGY_STEP_TOOL = "tool";
    private static final String AGY_TOOL_RUN_COMMAND = "run_command";
    private static final String AGY_STATE_ACTIVE = "ACTIVE";
    private static final String AGY_STATE_DONE = "DONE";
    private static final double MILLIS_PER_SECOND = 1000.0d;
    private static final Pattern SAFE_EVENT_TYPE =
            Pattern.compile("[A-Za-z0-9_.-]{1,80}");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RuntimeOutputRedactor outputRedactor;
    private final RuntimeCommandPolicy commandPolicy;
    private final CodexEventNormalizer codexNormalizer;
    private final Set<String> antigravityStreamedTextExecutions =
            ConcurrentHashMap.newKeySet();
    public RuntimeEventDecoder(RuntimeOutputRedactor outputRedactor) {
        this(outputRedactor, RuntimeCommandPolicy.classify(),
                new CodexEventNormalizer());
    }

    public RuntimeEventDecoder(RuntimeOutputRedactor outputRedactor,
                               RuntimeCommandPolicy commandPolicy) {
        this(outputRedactor, commandPolicy, new CodexEventNormalizer());
    }

    public RuntimeEventDecoder(RuntimeOutputRedactor outputRedactor,
                               RuntimeCommandPolicy commandPolicy,
                               CodexEventNormalizer codexNormalizer) {
        this.outputRedactor = Objects.requireNonNull(
                outputRedactor, "outputRedactor");
        this.commandPolicy = Objects.requireNonNull(
                commandPolicy, "commandPolicy");
        this.codexNormalizer = Objects.requireNonNull(
                codexNormalizer, "codexNormalizer");
    }

    public DecodedEvent decode(String executionId, long sequence,
                               String providerLine) {
        return decode(executionId, sequence, providerLine, null, null);
    }

    public DecodedEvent decode(
            String executionId, long sequence, String providerLine,
            RuntimeCapabilityMaterialization capabilities) {
        return decode(executionId, sequence, providerLine, capabilities, null);
    }

    public DecodedEvent decode(
            String executionId, long sequence, String providerLine,
            RuntimeCapabilityMaterialization capabilities,
            WorkspaceLayout workspaceLayout) {
        return decode(executionId, sequence, providerLine, capabilities,
                workspaceLayout, null);
    }

    /**
     * 按选定 CLI 方言解码单行输出；未指定方言或方言为 Codex 时沿用既有 Codex 解码逻辑。
     *
     * @param executionId 执行标识
     * @param sequence 单调事件序号
     * @param providerLine 原始输出行
     * @param capabilities 已物化能力上下文（可空）
     * @param workspaceLayout 工作区布局（可空）
     * @param dialect 当前 CLI 方言（可空）
     * @return 解码结果
     */
    public DecodedEvent decode(
            String executionId, long sequence, String providerLine,
            RuntimeCapabilityMaterialization capabilities,
            WorkspaceLayout workspaceLayout,
            CliDialect dialect) {
        Objects.requireNonNull(providerLine, "providerLine");
        if (dialect != null && dialect.type() == AgentType.ANTIGRAVITY) {
            return decodeAntigravity(executionId, sequence, providerLine,
                    capabilities, workspaceLayout);
        }
        JsonNode root = parseObject(providerLine);
        String providerEventType = providerEventType(root);

        boolean chatRecognized = !codexNormalizer.normalize(providerLine)
                .isEmpty();
        boolean workbenchRecognized = !chatRecognized
                && isWorkbenchSpecificEvent(root, providerEventType);
        if (!chatRecognized && !workbenchRecognized) {
            return DecodedEvent.skipped();
        }

        boolean turnFailed = TURN_FAILED.equals(providerEventType);
        RuntimeEventType eventType = turnFailed
                ? RuntimeEventType.DIAGNOSTIC : RuntimeEventType.OUTPUT;
        String assistantText = normalizedAssistantText(
                root, providerEventType, capabilities);
        SemanticProjection projection = eventType == RuntimeEventType.OUTPUT
                ? semantics(root, providerEventType,
                capabilities, workspaceLayout)
                : SemanticProjection.empty();
        String safePayload = providerEventType.isEmpty()
                ? "unstructured provider output suppressed"
                : providerEventType;
        return new DecodedEvent(new RuntimeEvent(
                executionId, sequence, eventType, safePayload,
                assistantText, projection.getEvents()),
                providerEventType, turnFailed);
    }

    public String providerEventType(String providerLine) {
        return providerEventType(parseObject(providerLine));
    }

    /**
     * 释放指定执行在解码器内的临时状态（防止异常/取消/超时时泄漏）。
     *
     * @param executionId 执行标识
     */
    public void releaseExecution(String executionId) {
        if (executionId != null) {
            antigravityStreamedTextExecutions.remove(executionId);
        }
    }

    private DecodedEvent decodeAntigravity(
            String executionId, long sequence, String providerLine,
            RuntimeCapabilityMaterialization capabilities,
            WorkspaceLayout workspaceLayout) {
        JsonNode root = parseObject(providerLine);
        String event = safeTextField(root, "event");
        if (event.isEmpty()) {
            return DecodedEvent.skipped();
        }
        if (AGY_EVENT_INIT.equals(event)) {
            return new DecodedEvent(new RuntimeEvent(
                    executionId, sequence, RuntimeEventType.OUTPUT, AGY_EVENT_INIT),
                    AGY_EVENT_INIT, false);
        }
        if (AGY_EVENT_STEP_UPDATE.equals(event)) {
            return decodeAntigravityStepUpdate(
                    executionId, sequence, root.get("step_update"),
                    capabilities, workspaceLayout);
        }
        if (AGY_EVENT_RESULT.equals(event)) {
            return decodeAntigravityResult(
                    executionId, sequence, root.get("result"), capabilities);
        }
        return DecodedEvent.skipped();
    }

    private DecodedEvent decodeAntigravityStepUpdate(
            String executionId, long sequence, JsonNode step,
            RuntimeCapabilityMaterialization capabilities,
            WorkspaceLayout workspaceLayout) {
        if (step == null || !step.isObject()) {
            return DecodedEvent.skipped();
        }
        String stepType = textual(step.get("step_type"));
        if (AGY_STEP_AGENT_RESPONSE.equals(stepType)) {
            return decodeAntigravityAgentResponse(executionId, sequence, step, capabilities);
        }
        if (AGY_STEP_TOOL.equals(stepType)) {
            return decodeAntigravityToolStep(
                    executionId, sequence, step, capabilities, workspaceLayout);
        }
        return DecodedEvent.skipped();
    }

    private DecodedEvent decodeAntigravityAgentResponse(
            String executionId, long sequence, JsonNode step,
            RuntimeCapabilityMaterialization capabilities) {
        String textDelta = textual(step.get("text_delta"));
        if (textDelta == null || textDelta.isEmpty()) {
            return DecodedEvent.skipped();
        }
        String safeDelta = redactAndBoundText(textDelta, capabilities);
        if (safeDelta.isEmpty()) {
            return DecodedEvent.skipped();
        }
        antigravityStreamedTextExecutions.add(executionId);
        // RuntimeEvent 禁止空白 normalizedAssistantText，仅含换行/空格的增量直接封装为 agent_chunk。
        if (safeDelta.trim().isEmpty()) {
            return new DecodedEvent(new RuntimeEvent(
                    executionId, sequence, RuntimeEventType.OUTPUT,
                    AGY_EVENT_STEP_UPDATE, null,
                    Collections.singletonList(RuntimeSemanticEvent.agentChunk(safeDelta))),
                    AGY_EVENT_STEP_UPDATE, false);
        }
        return new DecodedEvent(new RuntimeEvent(
                executionId, sequence, RuntimeEventType.OUTPUT,
                AGY_EVENT_STEP_UPDATE, safeDelta),
                AGY_EVENT_STEP_UPDATE, false);
    }

    private DecodedEvent decodeAntigravityToolStep(
            String executionId, long sequence, JsonNode step,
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
        if (toolName == null || callId == null) {
            return DecodedEvent.skipped();
        }
        List<RuntimeSemanticEvent> events;
        if (AGY_STATE_ACTIVE.equals(state)) {
            events = antigravityToolStartedEvents(
                    toolName, callId, toolInfo, capabilities, workspaceLayout);
        } else if (AGY_STATE_DONE.equals(state)) {
            events = antigravityToolFinishedEvents(
                    step, toolName, callId, toolInfo, capabilities, workspaceLayout);
        } else {
            return DecodedEvent.skipped();
        }
        return new DecodedEvent(new RuntimeEvent(
                executionId, sequence, RuntimeEventType.OUTPUT,
                AGY_EVENT_STEP_UPDATE, null, events),
                AGY_EVENT_STEP_UPDATE, false);
    }

    private List<RuntimeSemanticEvent> antigravityToolStartedEvents(
            String toolName, String callId, JsonNode toolInfo,
            RuntimeCapabilityMaterialization capabilities,
            WorkspaceLayout workspaceLayout) {
        List<RuntimeSemanticEvent> events = new ArrayList<RuntimeSemanticEvent>();
        String rawInput = extractAntigravityToolInput(toolName, toolInfo);
        if (rawInput == null || rawInput.isEmpty()) {
            events.add(RuntimeSemanticEvent.toolStarted(toolName, callId, "RUNNING"));
        } else {
            events.add(RuntimeSemanticEvent.toolStarted(
                    toolName, callId, "RUNNING",
                    safeCommandContent(rawInput, capabilities)));
        }
        if (AGY_TOOL_RUN_COMMAND.equals(toolName)
                && rawInput != null && !rawInput.isEmpty()
                && workspaceLayout != null) {
            String repoKey = new RuntimeRepositoryPathResolver(workspaceLayout)
                    .repositoryKeyForWorkingDirectory(
                            workspaceLayout.getPrimaryRepositoryRoot().toString());
            RuntimeCommandClass commandClass = commandPolicy.assess(rawInput).getCommandClass();
            events.add(RuntimeSemanticEvent.commandStarted(repoKey, commandClass.name()));
            addProgress(events, repoKey, commandClass, "RUNNING", "命令已启动");
        }
        return events;
    }

    private List<RuntimeSemanticEvent> antigravityToolFinishedEvents(
            JsonNode step, String toolName, String callId, JsonNode toolInfo,
            RuntimeCapabilityMaterialization capabilities,
            WorkspaceLayout workspaceLayout) {
        List<RuntimeSemanticEvent> events = new ArrayList<RuntimeSemanticEvent>();
        JsonNode errorNode = toolInfo != null && toolInfo.isObject()
                ? toolInfo.get("error") : null;
        boolean isError = errorNode != null && !errorNode.isNull();
        String status = isError ? "FAILED" : "SUCCEEDED";
        String rawOutput = extractAntigravityToolOutput(toolInfo, errorNode, isError);
        String safeOutput = safeRawOutput(rawOutput, capabilities);
        RuntimeSemanticEvent finished = RuntimeSemanticEvent.toolFinished(
                toolName, callId, status, safeOutput);
        Long durationMs = extractDurationMs(step);
        if (durationMs != null
                && durationMs.longValue() <= RuntimeSemanticEvent.MAX_TOOL_DURATION_MILLIS) {
            finished = finished.withDurationMs(durationMs.longValue());
        }
        events.add(finished);
        String rawCommand = extractAntigravityToolInput(toolName, toolInfo);
        if (AGY_TOOL_RUN_COMMAND.equals(toolName)
                && rawCommand != null && !rawCommand.isEmpty()
                && workspaceLayout != null) {
            String repoKey = new RuntimeRepositoryPathResolver(workspaceLayout)
                    .repositoryKeyForWorkingDirectory(
                            workspaceLayout.getPrimaryRepositoryRoot().toString());
            RuntimeCommandClass commandClass = commandPolicy.assess(rawCommand).getCommandClass();
            events.add(RuntimeSemanticEvent.commandFinished(
                    repoKey, commandClass.name(), null, status));
            addProgress(events, repoKey, commandClass,
                    isError ? "FAILED" : "PASSED",
                    isError ? "命令执行失败" : "命令已完成");
        }
        return events;
    }

    private DecodedEvent decodeAntigravityResult(
            String executionId, long sequence, JsonNode resultNode,
            RuntimeCapabilityMaterialization capabilities) {
        boolean alreadyStreamed = antigravityStreamedTextExecutions.remove(executionId);
        String status = resultNode != null && resultNode.isObject()
                ? textual(resultNode.get("status")) : null;
        if ("SUCCESS".equalsIgnoreCase(status)) {
            String response = resultNode == null ? null : textual(resultNode.get("response"));
            String fallbackText = !alreadyStreamed
                    && response != null && !response.trim().isEmpty()
                    ? redactAndBoundText(response, capabilities)
                    : null;
            if (fallbackText != null && fallbackText.trim().isEmpty()) {
                fallbackText = null;
            }
            return new DecodedEvent(new RuntimeEvent(
                    executionId, sequence, RuntimeEventType.OUTPUT,
                    AGY_EVENT_RESULT, fallbackText),
                    AGY_EVENT_RESULT, false);
        }
        return new DecodedEvent(new RuntimeEvent(
                executionId, sequence, RuntimeEventType.DIAGNOSTIC, AGY_EVENT_RESULT),
                AGY_EVENT_RESULT, true);
    }

    private String safeTextField(JsonNode root, String fieldName) {
        JsonNode value = root == null ? null : root.get(fieldName);
        if (value != null && value.isTextual()
                && SAFE_EVENT_TYPE.matcher(value.asText()).matches()) {
            return value.asText();
        }
        return "";
    }

    private String redactAndBoundText(
            String raw, RuntimeCapabilityMaterialization capabilities) {
        String safe = capabilities == null ? raw : capabilities.redact(raw, outputRedactor);
        return outputRedactor.boundEvidenceLine(safe, RuntimeEvent.MAX_SAFE_PAYLOAD_LENGTH);
    }

    private String safeRawOutput(
            String output, RuntimeCapabilityMaterialization capabilities) {
        String source = output == null ? "" : output;
        String redacted = capabilities == null
                ? source : capabilities.redact(source, outputRedactor);
        return outputRedactor.sanitizeDisplayText(redacted);
    }

    private String extractAntigravityToolInput(String toolName, JsonNode toolInfo) {
        if (toolInfo == null || !toolInfo.isObject()) {
            return null;
        }
        JsonNode parameters = toolInfo.get("parameters");
        if (parameters == null || parameters.isNull()) {
            return null;
        }
        if (AGY_TOOL_RUN_COMMAND.equals(toolName) && parameters.isObject()) {
            String cmd = textual(parameters.get("CommandLine"));
            if (cmd == null || cmd.isEmpty()) {
                cmd = textual(parameters.get("command"));
            }
            if (cmd != null && !cmd.isEmpty()) {
                return cmd;
            }
        }
        return parameters.isObject() && parameters.isEmpty() ? null : parameters.toString();
    }

    private String extractAntigravityToolOutput(
            JsonNode toolInfo, JsonNode errorNode, boolean isError) {
        if (isError) {
            String message = errorNode.isObject() ? textual(errorNode.get("message")) : null;
            if (message != null && !message.isEmpty()) {
                return message;
            }
            return errorNode.isTextual() ? errorNode.asText() : errorNode.toString();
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

    private Long extractDurationMs(JsonNode step) {
        JsonNode duration = step == null ? null : step.get("duration_seconds");
        if (duration == null || !duration.isNumber()) {
            return null;
        }
        double seconds = duration.asDouble();
        if (Double.isNaN(seconds) || Double.isInfinite(seconds) || seconds < 0.0d) {
            return null;
        }
        return Long.valueOf(Math.round(seconds * MILLIS_PER_SECOND));
    }

    private String identifierOrFallback(String primary, String secondary, String defaultValue) {
        String first = primary == null ? null : primary.trim();
        if (first != null && !first.isEmpty()
                && first.length() <= 256 && !containsControlCharacter(first)) {
            return first;
        }
        String second = secondary == null ? null : secondary.trim();
        if (second != null && !second.isEmpty()
                && second.length() <= 256 && !containsControlCharacter(second)) {
            return second;
        }
        return defaultValue;
    }

    private boolean isWorkbenchSpecificEvent(
            JsonNode root, String providerEventType) {
        if (root == null) {
            return false;
        }
        if (!ITEM_STARTED.equals(providerEventType)
                && !ITEM_COMPLETED.equals(providerEventType)) {
            return false;
        }
        JsonNode item = root.get("item");
        if (item == null || !item.isObject()) {
            return false;
        }
        String itemType = item.path("type").asText("");
        return MCP_TOOL_CALL.equals(itemType)
                || FILE_CHANGE.equals(itemType);
    }

    private String providerEventType(JsonNode root) {
        JsonNode type = root == null ? null : root.get("type");
        if (type != null && type.isTextual()
                && SAFE_EVENT_TYPE.matcher(type.asText()).matches()) {
            return type.asText();
        }
        return "";
    }

    private JsonNode parseObject(String providerLine) {
        try {
            JsonNode root = MAPPER.readTree(providerLine);
            return root != null && root.isObject() ? root : null;
        } catch (IOException | RuntimeException failure) {
            return null;
        }
    }

    private String normalizedAssistantText(
            JsonNode root, String providerEventType,
            RuntimeCapabilityMaterialization capabilities) {
        if (root == null || !ITEM_COMPLETED.equals(providerEventType)) {
            return null;
        }
        JsonNode item = root.get("item");
        JsonNode text = item == null ? null : item.get("text");
        if (item == null || !"agent_message".equals(item.path("type").asText())
                || text == null || !text.isTextual()
                || text.asText().trim().isEmpty()) {
            return null;
        }
        String safe = text.asText();
        if (capabilities != null) {
            safe = capabilities.redact(safe, outputRedactor);
        }
        return outputRedactor.boundEvidenceLine(
                safe, RuntimeEvent.MAX_SAFE_PAYLOAD_LENGTH);
    }

    private SemanticProjection semantics(
            JsonNode root, String providerEventType,
            RuntimeCapabilityMaterialization capabilities,
            WorkspaceLayout workspaceLayout) {
        if (root == null || !ITEM_STARTED.equals(providerEventType)
                && !ITEM_COMPLETED.equals(providerEventType)) {
            return SemanticProjection.empty();
        }
        JsonNode item = root.get("item");
        if (item == null || !item.isObject()) {
            return SemanticProjection.empty();
        }
        String itemType = item.path("type").asText("");
        try {
            if ("command_execution".equals(itemType)) {
                return commandSemantics(
                        providerEventType, item, capabilities, workspaceLayout);
            }
            if (MCP_TOOL_CALL.equals(itemType)) {
                return mcpSemantics(providerEventType, item);
            }
            if (FILE_CHANGE.equals(itemType)) {
                return fileSemantics(
                        providerEventType, item, workspaceLayout);
            }
        } catch (IllegalArgumentException failure) {
            return SemanticProjection.empty();
        }
        return SemanticProjection.empty();
    }

    private SemanticProjection commandSemantics(
            String providerEventType, JsonNode item,
            RuntimeCapabilityMaterialization capabilities,
            WorkspaceLayout workspaceLayout) {
        JsonNode commandNode = item.get("command");
        if (commandNode == null || !commandNode.isTextual()) {
            return SemanticProjection.empty();
        }
        RuntimeCommandAssessment assessment = commandPolicy.assess(
                commandNode.asText());
        if (workspaceLayout == null) {
            return SemanticProjection.empty();
        }
        RuntimeRepositoryPathResolver resolver =
                new RuntimeRepositoryPathResolver(workspaceLayout);
        String cwd = textual(item.get("cwd"));
        if (cwd == null) {
            cwd = workspaceLayout.getPrimaryRepositoryRoot().toString();
        }
        String repositoryKey = resolver.repositoryKeyForWorkingDirectory(cwd);
        String callId = identifier(item.get("id"));
        if (callId == null) {
            return SemanticProjection.empty();
        }
        List<RuntimeSemanticEvent> events =
                new ArrayList<RuntimeSemanticEvent>();
        RuntimeCommandClass commandClass = assessment.getCommandClass();
        if (ITEM_STARTED.equals(providerEventType)) {
            events.add(RuntimeSemanticEvent.toolStarted(
                    "shell", callId, "RUNNING",
                    safeCommandContent(commandNode.asText(), capabilities)));
            events.add(RuntimeSemanticEvent.commandStarted(
                    repositoryKey, commandClass.name()));
            addProgress(events, repositoryKey, commandClass,
                    "RUNNING", "命令已启动");
        } else if (ITEM_COMPLETED.equals(providerEventType)) {
            Integer exitCode = integer(item.get("exit_code"));
            boolean succeeded = exitCode != null && exitCode.intValue() == 0
                    && !"failed".equals(item.path("status").asText());
            events.add(RuntimeSemanticEvent.toolFinished(
                    "shell", callId,
                    succeeded ? "SUCCEEDED" : "FAILED",
                    safeCommandOutput(item, capabilities)));
            events.add(RuntimeSemanticEvent.commandFinished(
                    repositoryKey, commandClass.name(), exitCode,
                    succeeded ? "SUCCEEDED" : "FAILED"));
            addProgress(events, repositoryKey, commandClass,
                    succeeded ? "PASSED" : "FAILED",
                    succeeded ? "命令已完成" : "命令执行失败");
        }
        return SemanticProjection.of(events);
    }

    private String safeCommandContent(
            String command,
            RuntimeCapabilityMaterialization capabilities) {
        String redacted = capabilities == null
                ? command : capabilities.redact(command, outputRedactor);
        return outputRedactor.boundEvidenceLine(
                outputRedactor.sanitizeDisplayText(redacted),
                RuntimeEvent.MAX_SAFE_PAYLOAD_LENGTH);
    }

    private String safeCommandOutput(
            JsonNode item,
            RuntimeCapabilityMaterialization capabilities) {
        String output = textual(item.get("aggregated_output"));
        if (output == null) {
            output = "";
        }
        String redacted = capabilities == null
                ? output : capabilities.redact(output, outputRedactor);
        return outputRedactor.sanitizeDisplayText(redacted);
    }

    private void addProgress(
            List<RuntimeSemanticEvent> events, String repositoryKey,
            RuntimeCommandClass commandClass, String status,
            String summary) {
        if (commandClass == RuntimeCommandClass.TEST) {
            events.add(RuntimeSemanticEvent.testProgress(
                    repositoryKey, "runtime-test-command", status, summary));
        } else if (commandClass == RuntimeCommandClass.BUILD) {
            events.add(RuntimeSemanticEvent.testProgress(
                    repositoryKey, "runtime-build-command", status, summary));
        }
    }

    private SemanticProjection mcpSemantics(
            String providerEventType, JsonNode item) {
        String callId = identifier(item.get("id"));
        String server = identifier(item.get("server"));
        String tool = identifier(item.get("tool"));
        if (callId == null || server == null || tool == null) {
            return SemanticProjection.empty();
        }
        String displayTool = server + "/" + tool;
        if (ITEM_STARTED.equals(providerEventType)) {
            return SemanticProjection.of(Collections.singletonList(
                    RuntimeSemanticEvent.toolStarted(
                            displayTool, callId, "RUNNING")));
        }
        String providerStatus = item.path("status").asText("");
        String status = "completed".equals(providerStatus)
                ? "SUCCEEDED" : "FAILED";
        return SemanticProjection.of(Collections.singletonList(
                RuntimeSemanticEvent.toolFinished(
                        displayTool, callId, status)));
    }

    private SemanticProjection fileSemantics(
            String providerEventType, JsonNode item,
            WorkspaceLayout workspaceLayout) {
        if (!ITEM_COMPLETED.equals(providerEventType)
                || workspaceLayout == null
                || !"completed".equals(item.path("status").asText())) {
            return SemanticProjection.empty();
        }
        RuntimeRepositoryPathResolver resolver =
                new RuntimeRepositoryPathResolver(workspaceLayout);
        String itemId = identifier(item.get("id"));
        JsonNode changes = item.get("changes");
        if (itemId == null || changes == null || !changes.isArray()) {
            return SemanticProjection.empty();
        }
        List<RuntimeSemanticEvent> events =
                new ArrayList<RuntimeSemanticEvent>();
        for (JsonNode change : changes) {
            String path = textual(change.get("path"));
            String changeType = changeType(textual(change.get("kind")));
            if (path == null || changeType == null) {
                continue;
            }
            try {
                RuntimeRepositoryPathResolver.ResolvedFile resolved =
                        resolver.resolveFile(path);
                String contentVersion = "sha256:" + CanonicalHashing.sha256(
                        itemId + "\n" + resolved.getRepositoryKey()
                                + "\n" + resolved.getRelativePath()
                                + "\n" + changeType);
                events.add(RuntimeSemanticEvent.fileChanged(
                        resolved.getRepositoryKey(), resolved.getRelativePath(),
                        changeType, contentVersion));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return SemanticProjection.of(events);
    }

    private String changeType(String providerKind) {
        if (providerKind == null) {
            return null;
        }
        String normalized = providerKind.toLowerCase(Locale.ROOT);
        if ("add".equals(normalized)) {
            return "ADDED";
        }
        if ("delete".equals(normalized)) {
            return "DELETED";
        }
        if ("update".equals(normalized)) {
            return "MODIFIED";
        }
        return null;
    }

    private String identifier(JsonNode node) {
        String value = textual(node);
        if (value == null || value.trim().isEmpty()
                || value.length() > 256
                || containsControlCharacter(value)) {
            return null;
        }
        return value.trim();
    }

    private String textual(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }

    private Integer integer(JsonNode node) {
        return node != null && node.canConvertToInt()
                ? Integer.valueOf(node.intValue()) : null;
    }

    private boolean containsControlCharacter(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 解码结果同时保留进程内核判定技术失败和安全阻断所需的事实。
     */
    @Getter
    public static final class DecodedEvent {

        private final RuntimeEvent event;
        private final String providerEventType;
        private final boolean turnFailed;

        private DecodedEvent(RuntimeEvent event, String providerEventType,
                             boolean turnFailed) {
            this.event = event;
            this.providerEventType = providerEventType;
            this.turnFailed = turnFailed;
        }

        /**
         * 未识别事件：不产生 RuntimeEvent，不发送到 sink。
         */
        public static DecodedEvent skipped() {
            return new DecodedEvent(null, "", false);
        }
    }

    @Getter
    private static final class SemanticProjection {

        private final List<RuntimeSemanticEvent> events;

        private SemanticProjection(List<RuntimeSemanticEvent> events) {
            this.events = Collections.unmodifiableList(
                    new ArrayList<RuntimeSemanticEvent>(events));
        }

        private static SemanticProjection empty() {
            return new SemanticProjection(
                    Collections.<RuntimeSemanticEvent>emptyList());
        }

        private static SemanticProjection of(
                List<RuntimeSemanticEvent> events) {
            return new SemanticProjection(events);
        }
    }
}
