package com.example.agentweb.infra.cli;

import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.config.cli.AgentCliProperties;
import com.example.agentweb.domain.shared.AgentType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Google Antigravity CLI ({@code agy}) 方言。
 *
 * <p>默认使用官方支持的无头流式 JSON 模式：
 * {@code agy --input-format stream-json --output-format stream-json --disable-slash-commands ...}，
 * 通过 stdin 传入单行 {@code {"event":"user","message":{"content":"..."}}} NDJSON 消息。
 * 当配置了 {@code args} 模板时，沿用 {@code ${MESSAGE}} 占位符渲染以兼容 stub 测试。</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
@Slf4j
public class AntigravityCliDialect implements CliDialect {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final AntigravityEventNormalizer NORMALIZER = new AntigravityEventNormalizer();
    private static final String MESSAGE_PLACEHOLDER = "${MESSAGE}";

    private static final String INPUT_FORMAT_FLAG = "--input-format";
    private static final String OUTPUT_FORMAT_FLAG = "--output-format";
    private static final String STREAM_JSON_VALUE = "stream-json";
    private static final String DISABLE_SLASH_COMMANDS_FLAG = "--disable-slash-commands";
    private static final String CONVERSATION_FLAG = "--conversation";
    private static final String MODEL_FLAG = "--model";
    private static final String EFFORT_FLAG = "--effort";
    private static final String DANGEROUSLY_SKIP_PERMISSIONS_FLAG = "--dangerously-skip-permissions";
    private static final String MODE_FLAG = "--mode";
    private static final String ACCEPT_EDITS_MODE_VALUE = "accept-edits";
    private static final String SANDBOX_FLAG = "--sandbox";
    private static final String SETTINGS_FLAG = "--settings";
    private static final String MODEL_PROVIDER_FIELD = "modelProvider";
    private static final String GEMINI_PROVIDER_VALUE = "gemini";
    private static final List<String> READ_ONLY_PERMISSIONS = List.of(
            "read_file(*)", "view_file(*)", "list_dir(*)", "grep_search(*)", "find_by_name(*)",
            "command(ls*)", "command(cat*)", "command(head*)", "command(tail*)",
            "command(find*)", "command(grep*)", "command(rg*)", "command(wc*)",
            "command(pwd*)", "command(git status*)", "command(git diff*)",
            "command(git log*)", "command(git show*)", "command(git rev-parse*)",
            "command(git merge-base*)", "command(git branch*)", "command(git ls-files*)");
    private static final List<String> WRITE_PERMISSIONS = List.of(
            "read_file(*)", "view_file(*)", "list_dir(*)", "grep_search(*)", "find_by_name(*)",
            "write_file(*)", "edit_file(*)", "write_to_file(*)",
            "replace_file_content(*)", "multi_replace_file_content(*)", "sed_file(*)",
            "command(*)");
    private static final List<String> WRITE_DENIED_PERMISSIONS = List.of(
            "command(git push*)", "command(*git push*)");
    private static final String ADD_DIR_FLAG = "--add-dir";

    private static final String EVENT_FIELD = "event";
    private static final String INIT_EVENT = "init";
    private static final String RESULT_EVENT = "result";
    private static final String CONVERSATION_ID_FIELD = "conversation_id";
    private static final String CONVERSATION_ID_MARKER = "\"conversation_id\"";
    private static final String RESULT_EVENT_MARKER = "\"result\"";

    @Override
    public AgentType type() {
        return AgentType.ANTIGRAVITY;
    }

    @Override
    public String credentialEnvironmentVariable() {
        return "GEMINI_API_KEY";
    }

    @Override
    public String endpointEnvironmentVariable() {
        return "GOOGLE_GEMINI_BASE_URL";
    }

    @Override
    public List<String> buildCommand(BuildContext ctx) {
        AgentCliProperties.Client cfg = ctx.getConfig();
        validateExec(cfg);

        if (hasTemplateArgs(cfg)) {
            List<String> tplCmd = renderTemplate(cfg, ctx.getUserMessage());
            log.debug("antigravity-command-built path=template resumeId={} argCount={}",
                    ctx.getResumeId(), tplCmd.size());
            return tplCmd;
        }

        List<String> cmd = renderStreamJson(cfg, ctx);
        log.debug("antigravity-command-built path=stream-json resumeId={} resuming={} argCount={}",
                ctx.getResumeId(), isNonBlank(ctx.getResumeId()), cmd.size());
        return cmd;
    }

    @Override
    public String formatStdinInput(String prompt, AgentCliProperties.Client config) {
        String safePrompt = prompt == null ? "" : prompt;
        if (hasTemplateArgs(config)) {
            return safePrompt;
        }
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        root.put(EVENT_FIELD, "user");
        ObjectNode message = OBJECT_MAPPER.createObjectNode();
        message.put("content", safePrompt);
        root.set("message", message);
        return root.toString();
    }

    @Override
    public boolean requiresStdinTrailingNewline(AgentCliProperties.Client config) {
        return !hasTemplateArgs(config);
    }

    @Override
    public String extractResumeId(String stdoutLine) {
        if (stdoutLine == null || !stdoutLine.contains(CONVERSATION_ID_MARKER)) {
            return null;
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(stdoutLine);
            if (node == null || !node.isObject()) {
                return null;
            }
            String event = readNonEmptyString(node, EVENT_FIELD);
            if (INIT_EVENT.equals(event)) {
                return readNonEmptyString(node, CONVERSATION_ID_FIELD);
            }
            if (RESULT_EVENT.equals(event)) {
                return readNonEmptyString(node.path(RESULT_EVENT), CONVERSATION_ID_FIELD);
            }
            return null;
        } catch (Exception ignored) {
            return null;
        }
    }

    @Override
    public List<String> normalizeChunk(String stdoutLine) {
        return NORMALIZER.normalize(stdoutLine);
    }

    @Override
    public boolean isTurnEnd(String stdoutLine) {
        if (stdoutLine == null || !stdoutLine.contains(RESULT_EVENT_MARKER)) {
            return false;
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(stdoutLine);
            if (node == null || !node.isObject()) {
                return false;
            }
            return RESULT_EVENT.equals(readNonEmptyString(node, EVENT_FIELD));
        } catch (Exception ignored) {
            return false;
        }
    }

    private void validateExec(AgentCliProperties.Client cfg) {
        if (cfg == null || cfg.getExec() == null || cfg.getExec().trim().isEmpty()) {
            throw new IllegalStateException("Executable not configured");
        }
    }

    private boolean hasTemplateArgs(AgentCliProperties.Client cfg) {
        return cfg != null && cfg.getArgs() != null && !cfg.getArgs().isEmpty();
    }

    private List<String> renderTemplate(AgentCliProperties.Client cfg, String userMessage) {
        List<String> cmd = new ArrayList<String>();
        cmd.add(cfg.getExec());
        String safeMessage = userMessage == null ? "" : userMessage;
        for (String arg : cfg.getArgs()) {
            if (arg.contains(MESSAGE_PLACEHOLDER)) {
                cmd.add(arg.replace(MESSAGE_PLACEHOLDER, safeMessage));
            } else {
                cmd.add(arg);
            }
        }
        return cmd;
    }

    private List<String> renderStreamJson(AgentCliProperties.Client cfg, BuildContext ctx) {
        List<String> cmd = new ArrayList<String>();
        cmd.add(cfg.getExec());
        cmd.add(INPUT_FORMAT_FLAG);
        cmd.add(STREAM_JSON_VALUE);
        cmd.add(OUTPUT_FORMAT_FLAG);
        cmd.add(STREAM_JSON_VALUE);
        cmd.add(DISABLE_SLASH_COMMANDS_FLAG);

        appendKeyValueIfPresent(cmd, CONVERSATION_FLAG, ctx.getResumeId());
        String resolvedModel = resolveModel(cfg, ctx);
        appendKeyValueIfPresent(cmd, MODEL_FLAG, resolvedModel);
        if (isNonBlank(resolvedModel)) {
            appendKeyValueIfPresent(cmd, EFFORT_FLAG, ctx.getReasoningEffort());
        }

        boolean bypass = cfg.isSandboxBypass() || ctx.isSandboxBypassOverride();
        if (bypass) {
            cmd.add(DANGEROUSLY_SKIP_PERMISSIONS_FLAG);
        } else if (ctx.getSandboxMode() == SandboxMode.READ_ONLY) {
            cmd.add(SANDBOX_FLAG);
        } else if (ctx.getSandboxMode() == SandboxMode.WORKSPACE_WRITE) {
            cmd.add(MODE_FLAG);
            cmd.add(ACCEPT_EDITS_MODE_VALUE);
            cmd.add(SANDBOX_FLAG);
        }

        String settingsJson = buildSettingsJson(ctx, bypass);
        if (settingsJson != null) {
            cmd.add(SETTINGS_FLAG);
            cmd.add(settingsJson);
        }

        for (String dir : ctx.getAdditionalDirs()) {
            appendKeyValueIfPresent(cmd, ADD_DIR_FLAG, dir);
        }
        if (cfg.getExtraArgs() != null && !cfg.getExtraArgs().isEmpty()) {
            cmd.addAll(cfg.getExtraArgs());
        }
        return cmd;
    }

    private String buildSettingsJson(BuildContext ctx, boolean bypass) {
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        if (ctx.isExplicitApiKey()) {
            root.put(MODEL_PROVIDER_FIELD, GEMINI_PROVIDER_VALUE);
        }
        List<String> allows = resolveHeadlessPermissions(ctx.getSandboxMode(), bypass, ctx.isWorkflowMcpEnabled());
        List<String> denies = resolveDeniedPermissions(ctx.getSandboxMode(), bypass);
        if (!allows.isEmpty() || !denies.isEmpty()) {
            ObjectNode permissions = root.putObject("permissions");
            appendPermissionArray(permissions, "allow", allows);
            appendPermissionArray(permissions, "deny", denies);
        }
        return root.isEmpty() ? null : root.toString();
    }

    private void appendPermissionArray(ObjectNode permissions, String field, List<String> rules) {
        if (rules.isEmpty()) {
            return;
        }
        var array = permissions.putArray(field);
        for (String rule : rules) {
            array.add(rule);
        }
    }

    private List<String> resolveDeniedPermissions(SandboxMode sandboxMode, boolean bypass) {
        if (bypass || sandboxMode != SandboxMode.WORKSPACE_WRITE) {
            return List.of();
        }
        return WRITE_DENIED_PERMISSIONS;
    }

    private List<String> resolveHeadlessPermissions(SandboxMode sandboxMode, boolean bypass, boolean workflowMcpEnabled) {
        if (bypass) {
            return List.of();
        }
        List<String> base = switch (sandboxMode == null ? SandboxMode.READ_ONLY : sandboxMode) {
            case READ_ONLY -> READ_ONLY_PERMISSIONS;
            case WORKSPACE_WRITE -> WRITE_PERMISSIONS;
            default -> List.of();
        };
        if (!workflowMcpEnabled) {
            return base;
        }
        List<String> withMcp = new ArrayList<>(base);
        withMcp.add("mcp_agent_workflow_*");
        return List.copyOf(withMcp);
    }

    private String resolveModel(AgentCliProperties.Client cfg, BuildContext ctx) {
        if (isNonBlank(ctx.getModel())) {
            return ctx.getModel().trim();
        }
        return cfg.getModel();
    }

    private void appendKeyValueIfPresent(List<String> cmd, String flag, String value) {
        if (!isNonBlank(value)) {
            return;
        }
        cmd.add(flag);
        cmd.add(value.trim());
    }

    private boolean isNonBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private String readNonEmptyString(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode valueNode = node.get(field);
        if (valueNode == null || valueNode.isNull()) {
            return null;
        }
        String value = valueNode.asText();
        return (value == null || value.isEmpty()) ? null : value;
    }
}
