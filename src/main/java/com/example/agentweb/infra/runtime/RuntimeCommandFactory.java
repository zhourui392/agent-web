package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.domain.capability.McpTransport;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;

import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 根据完整执行计划生成不经 Shell 拼接的 Provider 命令 token。
 *
 * @author alex
 * @since 2026-08-01
 */
public final class RuntimeCommandFactory {

    private static final char NEWLINE = '\n';
    private static final char CARRIAGE_RETURN = '\r';
    private static final char NULL_CHARACTER = '\0';
    private static final int MAX_INSTRUCTIONS_LENGTH = 32_768;
    private static final int MAX_QUOTED_LENGTH = 4_096;

    private final String codexCommand;
    private final boolean sandboxBypass;

    public RuntimeCommandFactory(String codexCommand) {
        this(codexCommand, false);
    }

    public RuntimeCommandFactory(String codexCommand, boolean sandboxBypass) {
        this.codexCommand = requireSafeToken(codexCommand, "Codex command");
        this.sandboxBypass = sandboxBypass;
    }

    public List<String> create(
            AgentExecutionPlan plan,
            RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace) {
        if (plan != null && (!plan.getCapabilityBinding().getSkills().isEmpty()
                || !plan.getCapabilityBinding().getMcpServers().isEmpty())) {
            throw new IllegalStateException(
                    "selected Runtime capabilities must be materialized");
        }
        return create(plan, workspace,
                RuntimeCapabilityMaterialization.empty(
                        plan == null ? "missing" : plan.getCapabilityBinding().getBindingHash()));
    }

    public List<String> create(
            AgentExecutionPlan plan,
            RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace,
            RuntimeCapabilityMaterialization capabilities) {
        if (plan == null || workspace == null) {
            throw new IllegalArgumentException("runtime plan and workspace are required");
        }
        if (capabilities == null || !plan.getCapabilityBinding().getBindingHash()
                .equals(capabilities.getBindingHash())) {
            throw new IllegalStateException(
                    "materialized capabilities do not match Runtime plan");
        }
        if (plan.getRuntimeSelection().getAgentType() != AgentType.CODEX) {
            throw new IllegalStateException("process Runtime currently supports Codex only");
        }
        List<String> command = createCommonRuntimeCodexJsonPreamble(plan);
        if (plan.getResumeId() != null && !plan.getResumeId().isBlank()) {
            command.add("resume");
            command.add(plan.getResumeId().trim());
        }
        SandboxMode sandboxMode = plan.getWorkspaceLayout().getSandboxMode();
        if (!shouldBypassSandbox(plan)) {
            Collections.addAll(command, "--sandbox", sandboxToken(sandboxMode));
        }
        command.add("--cd");
        command.add(workspace.getPrimaryRepositoryRoot().toString());
        addAdditionalRoots(command, workspace, sandboxMode);
        addSkillOverrides(command, plan, workspace, capabilities.getSkills());
        addMcpOverrides(command, capabilities.getMcpServers());
        addWorkflowMcpOverrides(command, plan);
        addModelAndReasoning(command, plan);
        addSubAgentOverrides(command, plan);
        command.add("-");
        return Collections.unmodifiableList(command);
    }

    private void addAdditionalRoots(
            List<String> command,
            RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace,
            SandboxMode sandboxMode) {
        List<Path> additionalRoots = resolveAdditionalRoots(workspace, sandboxMode);
        for (Path root : additionalRoots) {
            if (!root.equals(workspace.getPrimaryRepositoryRoot())) {
                Collections.addAll(command, "--add-dir", root.toString());
            }
        }
    }

    private List<Path> resolveAdditionalRoots(
            RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace,
            SandboxMode sandboxMode) {
        if (sandboxMode == SandboxMode.WORKSPACE_WRITE) {
            if (!workspace.getWritableRoots().contains(workspace.getPrimaryRepositoryRoot())) {
                throw new IllegalStateException(
                        "workspace-write Codex runtime requires a writable primary repository");
            }
            return workspace.getWritableRoots();
        }
        return workspace.getReadableRoots();
    }

    private void addModelAndReasoning(List<String> command, AgentExecutionPlan plan) {
        if (plan.getRuntimeSelection().getModel() != null
                && !plan.getRuntimeSelection().getModel().isBlank()) {
            command.add("--model");
            command.add(plan.getRuntimeSelection().getModel());
        }
        if (plan.getRuntimeSelection().getReasoningEffort() != null
                && !plan.getRuntimeSelection().getReasoningEffort().isBlank()) {
            command.add("-c");
            command.add("model_reasoning_effort="
                    + plan.getRuntimeSelection().getReasoningEffort());
        }
    }

    private List<String> createCommonRuntimeCodexJsonPreamble(AgentExecutionPlan plan) {
        List<String> command = new ArrayList<String>();
        command.add(codexCommand);
        boolean subAgentExecution = plan.getSubAgentBinding() != null;
        if (shouldBypassSandbox(plan)) {
            Collections.addAll(command, "--dangerously-bypass-approvals-and-sandbox", "exec");
        } else {
            Collections.addAll(command, "--ask-for-approval", "never", "exec");
        }
        if (subAgentExecution && !plan.getSubAgentBinding().getHooks().isEmpty()) {
            command.add("--dangerously-bypass-hook-trust");
        }
        addOverride(command, "allow_login_shell=false");
        Collections.addAll(command, "--ephemeral", "--json");
        return command;
    }

    private boolean shouldBypassSandbox(AgentExecutionPlan plan) {
        boolean legacyYoloSubAgent = plan.getSubAgentBinding() != null
                && plan.getSubAgentBinding().getWorkspaceAccess() == SubAgentWorkspaceAccess.INHERIT_YOLO;
        return sandboxBypass || legacyYoloSubAgent;
    }

    private void addSubAgentOverrides(List<String> command, AgentExecutionPlan plan) {
        if (plan.getSubAgentBinding() == null) {
            return;
        }
        addOverride(command, "skills.bundled.enabled=false");
        if (plan.getSubAgentBinding().getContextWindowTokens() != null) {
            addOverride(command, "model_context_window="
                    + plan.getSubAgentBinding().getContextWindowTokens());
        }
        if (!plan.getSubAgentBinding().getDeveloperInstructions().isBlank()) {
            addOverride(command, "developer_instructions="
                    + quotedInstructions(plan.getSubAgentBinding().getDeveloperInstructions()));
        }
    }

    private String sandboxToken(SandboxMode sandboxMode) {
        if (sandboxMode == SandboxMode.READ_ONLY) {
            return "read-only";
        }
        if (sandboxMode == SandboxMode.WORKSPACE_WRITE) {
            return "workspace-write";
        }
        throw new IllegalStateException("unsupported Runtime sandbox mode");
    }

    private void addSkillOverrides(
            List<String> command,
            AgentExecutionPlan plan,
            RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace,
            List<RuntimeCapabilityMaterialization.MaterializedSkill> skills) {
        List<SkillConfigEntry> entries = new ArrayList<SkillConfigEntry>();
        if (plan.getSubAgentBinding() != null) {
            for (Path repositorySkill : discoverRepositorySkills(
                    workspace.getPrimaryRepositoryRoot())) {
                entries.add(new SkillConfigEntry(repositorySkill, false));
            }
        }
        for (RuntimeCapabilityMaterialization.MaterializedSkill skill : skills) {
            entries.add(new SkillConfigEntry(skill.getEntryPath(), true));
        }
        if (entries.isEmpty()) {
            return;
        }
        StringBuilder value = new StringBuilder("skills.config=[");
        for (int index = 0; index < entries.size(); index++) {
            if (index > 0) {
                value.append(',');
            }
            SkillConfigEntry entry = entries.get(index);
            value.append("{path=")
                    .append(quoted(entry.path().toString()))
                    .append(",enabled=").append(entry.enabled()).append('}');
        }
        value.append(']');
        addOverride(command, value.toString());
    }

    private List<Path> discoverRepositorySkills(Path repositoryRoot) {
        List<Path> result = new ArrayList<Path>();
        for (String relativeRoot : List.of(".agents/skills", ".codex/skills")) {
            Path root = repositoryRoot.resolve(relativeRoot);
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            try (Stream<Path> paths = Files.walk(root)) {
                paths.filter(path -> path.getFileName().toString().equals("SKILL.md"))
                        .filter(path -> Files.isRegularFile(
                                path, LinkOption.NOFOLLOW_LINKS))
                        .forEach(path -> result.add(path.toAbsolutePath().normalize()));
            } catch (IOException failure) {
                throw new IllegalStateException(
                        "repository Skills could not be isolated", failure);
            }
        }
        result.sort(Comparator.comparing(Path::toString));
        return result;
    }

    private void addMcpOverrides(
            List<String> command,
            List<RuntimeCapabilityMaterialization.MaterializedMcpServer> servers) {
        for (RuntimeCapabilityMaterialization.MaterializedMcpServer server : servers) {
            String id = requireBareKey(server.getId());
            String prefix = "mcp_servers." + id + ".";
            addMcpTransportOverrides(command, prefix, server);
            addOverride(command, prefix + "required=" + server.isRequired());
            addOverride(command, prefix + "startup_timeout_sec="
                    + server.getStartupTimeoutSeconds());
            addOverride(command, prefix + "tool_timeout_sec="
                    + server.getToolTimeoutSeconds());
            if (!server.getEnabledToolNames().isEmpty()
                    || !server.getDisabledToolNames().isEmpty()) {
                addOverride(command, prefix + "enabled_tools="
                        + array(server.getEnabledToolNames()));
                addOverride(command, prefix + "disabled_tools="
                        + array(server.getDisabledToolNames()));
            }
            addOverride(command, prefix
                    + "default_tools_approval_mode=\"writes\"");
        }
    }

    private void addWorkflowMcpOverrides(
            List<String> command, AgentExecutionPlan plan) {
        com.example.agentweb.app.runtime.port.WorkflowMcpBinding binding =
                plan.getWorkflowMcpBinding();
        if (binding == null || plan.getSubAgentBinding() != null) {
            return;
        }
        String id = requireBareKey(binding.getServerId());
        String prefix = "mcp_servers." + id + ".";
        addOverride(command, prefix + "url=" + quoted(binding.getEndpoint()));
        addOverride(command, prefix + "bearer_token_env_var="
                + quoted(binding.getTokenEnvVar()));
        addOverride(command, prefix + "required=false");
        addOverride(command, prefix + "startup_timeout_sec="
                + binding.getStartupTimeoutSeconds());
        addOverride(command, prefix + "tool_timeout_sec="
                + binding.getToolTimeoutSeconds());
        if (!binding.getApprovalMode().isBlank()) {
            addOverride(command, prefix + "default_tools_approval_mode="
                    + quoted(binding.getApprovalMode()));
        }
    }

    private void addMcpTransportOverrides(
            List<String> command, String prefix,
            RuntimeCapabilityMaterialization.MaterializedMcpServer server) {
        if (server.getTransport() == McpTransport.STDIO) {
            if (server.getCommand().isEmpty()) {
                throw new IllegalStateException("STDIO MCP command is required");
            }
            addOverride(command, prefix + "command="
                    + quoted(server.getCommand().get(0)));
            addOverride(command, prefix + "args="
                    + array(server.getCommand().subList(1, server.getCommand().size())));
            addOverride(command, prefix + "env_vars="
                    + array(server.getSecretEnvironmentVariables()));
            if (!server.getWorkingDirectory().isEmpty()) {
                addOverride(command, prefix + "cwd="
                        + quoted(server.getWorkingDirectory()));
            }
            return;
        }
        if (server.getTransport() != McpTransport.STREAMABLE_HTTP
                || server.getEndpoint().isEmpty()) {
            throw new IllegalStateException("unsupported MCP transport configuration");
        }
        addOverride(command, prefix + "url=" + quoted(server.getEndpoint()));
        if (server.getSecretEnvironmentVariables().size() > 1) {
            throw new IllegalStateException(
                    "STREAMABLE_HTTP MCP supports one bearer Secret reference");
        }
        if (!server.getSecretEnvironmentVariables().isEmpty()) {
            addOverride(command, prefix + "bearer_token_env_var="
                    + quoted(server.getSecretEnvironmentVariables().get(0)));
        }
    }

    private void addOverride(List<String> command, String value) {
        command.add("-c");
        command.add(value);
    }

    private String array(List<String> values) {
        StringBuilder result = new StringBuilder("[");
        for (int index = 0; index < values.size(); index++) {
            if (index > 0) {
                result.append(',');
            }
            result.append(quoted(values.get(index)));
        }
        return result.append(']').toString();
    }

    private String quotedInstructions(String value) {
        if (value == null || value.length() > MAX_INSTRUCTIONS_LENGTH) {
            throw new IllegalStateException("Runtime TOML developer instructions are invalid");
        }
        StringBuilder result = new StringBuilder("\"");
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == '\\' || character == '\"') {
                result.append('\\').append(character);
            } else if (character == '\n') {
                result.append("\\n");
            } else if (character == '\r') {
                result.append("\\r");
            } else if (character == '\t') {
                result.append("\\t");
            } else if (Character.isISOControl(character)) {
                throw new IllegalStateException(
                        "Runtime TOML developer instructions contain a control character");
            } else {
                result.append(character);
            }
        }
        return result.append('\"').toString();
    }

    private String quoted(String value) {
        if (value == null || value.length() > MAX_QUOTED_LENGTH) {
            throw new IllegalStateException("Runtime TOML value is invalid");
        }
        StringBuilder result = new StringBuilder("\"");
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == '\\' || character == '\"') {
                result.append('\\').append(character);
            } else if (Character.isISOControl(character)) {
                throw new IllegalStateException(
                        "Runtime TOML value contains a control character");
            } else {
                result.append(character);
            }
        }
        return result.append('\"').toString();
    }

    private String requireBareKey(String value) {
        if (value == null || !value.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,119}")) {
            throw new IllegalStateException("Runtime TOML key is unsafe");
        }
        return value;
    }

    private static String requireSafeToken(String value, String name) {
        if (value == null || value.trim().isEmpty()
                || value.indexOf(NEWLINE) >= 0 || value.indexOf(CARRIAGE_RETURN) >= 0
                || value.indexOf(NULL_CHARACTER) >= 0) {
            throw new IllegalArgumentException(name + " is unsafe");
        }
        return value;
    }

    private record SkillConfigEntry(Path path, boolean enabled) {
    }
}
