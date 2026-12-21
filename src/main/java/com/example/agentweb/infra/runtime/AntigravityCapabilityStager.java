package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.WorkflowMcpBinding;
import com.example.agentweb.domain.capability.McpTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 将已物化的模式 Skill 与 MCP 配置暂存到单次运行隔离目录的 {@code .agents/} 下，
 * 供 {@code agy --add-dir} 读取并在运行结束后由 {@link RuntimeCleanup} 自动清理。
 *
 * <p>不修改用户仓库或 {@code ~/.gemini}；MCP 配置只写入命令/地址与工作目录，绝不把明文秘密落盘。</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
public final class AntigravityCapabilityStager {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String STAGE_DIR = "antigravity-capabilities";
    private static final String AGENTS_DIR = ".agents";
    private static final String SKILLS_DIR = "skills";
    private static final String MCP_CONFIG_FILE = "mcp_config.json";
    private static final Set<PosixFilePermission> DIR_PERMS =
            PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> FILE_PERMS =
            PosixFilePermissions.fromString("rw-------");

    /**
     * 将 Skill 与 MCP 物化结果暂存到执行隔离目录。
     *
     * @param workspace 当前执行的隔离工作区
     * @param capabilities 已重验的能力物化结果
     * @return 暂存结果（无能力时返回空结果）
     * @throws IOException 目录创建或文件写入失败时抛出
     */
    public StagedCapabilities stage(
            RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace,
            RuntimeCapabilityMaterialization capabilities) throws IOException {
        return stage(workspace, capabilities, null);
    }

    /**
     * 将 Skill、MCP 与可选对话级并行任务 MCP 临时绑定暂存到执行隔离目录。
     *
     * @param workspace          当前执行的隔离工作区
     * @param capabilities       已重验的能力物化结果
     * @param workflowMcpBinding 可选并行任务 loopback MCP 绑定
     * @return 暂存结果（无能力且无内置绑定时返回空结果）
     * @throws IOException 目录创建或文件写入失败时抛出
     */
    public StagedCapabilities stage(
            RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace,
            RuntimeCapabilityMaterialization capabilities,
            WorkflowMcpBinding workflowMcpBinding) throws IOException {
        boolean emptyCaps = capabilities == null || isEmpty(capabilities);
        if (workspace == null || (emptyCaps && workflowMcpBinding == null)) {
            return StagedCapabilities.empty();
        }
        Path stageRoot = workspace.getExecutionRoot().resolve(STAGE_DIR);
        Path agentsDir = stageRoot.resolve(AGENTS_DIR);
        createSecureDirectory(stageRoot);
        createSecureDirectory(agentsDir);
        String prefix = emptyCaps ? "" : stageSkills(agentsDir, capabilities.getSkills());
        List<RuntimeCapabilityMaterialization.MaterializedMcpServer> servers =
                emptyCaps ? List.of() : capabilities.getMcpServers();
        stageMcpConfig(agentsDir, servers, workflowMcpBinding);
        return new StagedCapabilities(stageRoot.toString(), prefix);
    }

    private boolean isEmpty(RuntimeCapabilityMaterialization capabilities) {
        return capabilities.getSkills().isEmpty() && capabilities.getMcpServers().isEmpty();
    }

    private String stageSkills(
            Path agentsDir,
            List<RuntimeCapabilityMaterialization.MaterializedSkill> skills) throws IOException {
        if (skills.isEmpty()) {
            return "";
        }
        Path skillsRoot = agentsDir.resolve(SKILLS_DIR);
        createSecureDirectory(skillsRoot);
        StringBuilder header = new StringBuilder();
        header.append("<materialized_skills>\n");
        header.append("应用下列模式 Skill 时，请先读取对应 SKILL.md 文件：\n");
        for (RuntimeCapabilityMaterialization.MaterializedSkill skill : skills) {
            Path targetDir = skillsRoot.resolve(skill.getId());
            Path sourceDir = skill.getEntryPath().getParent();
            copyDirectory(sourceDir, targetDir);
            Path stagedEntry = targetDir.resolve(skill.getEntryPath().getFileName());
            header.append("- ").append(skill.getId()).append('@').append(skill.getVersion())
                    .append(": ").append(stagedEntry.toAbsolutePath()).append('\n');
        }
        header.append("</materialized_skills>\n\n");
        return header.toString();
    }

    private void stageMcpConfig(
            Path agentsDir,
            List<RuntimeCapabilityMaterialization.MaterializedMcpServer> servers,
            WorkflowMcpBinding workflowMcpBinding) throws IOException {
        if (servers.isEmpty() && workflowMcpBinding == null) {
            return;
        }
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode mcpServers = MAPPER.createObjectNode();
        for (RuntimeCapabilityMaterialization.MaterializedMcpServer server : servers) {
            mcpServers.set(server.getId(), toServerNode(server));
        }
        if (workflowMcpBinding != null) {
            mcpServers.set(workflowMcpBinding.getServerId(), toWorkflowNode(workflowMcpBinding));
        }
        root.set("mcpServers", mcpServers);
        Path configFile = agentsDir.resolve(MCP_CONFIG_FILE);
        Files.writeString(configFile, MAPPER.writeValueAsString(root), StandardCharsets.UTF_8);
        applyPermissions(configFile, FILE_PERMS);
    }

    private ObjectNode toWorkflowNode(WorkflowMcpBinding binding) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("url", binding.getEndpoint());
        node.put("serverUrl", binding.getEndpoint());
        ObjectNode headers = node.putObject("headers");
        headers.put("Authorization", "Bearer " + binding.copyToken());
        return node;
    }

    private ObjectNode toServerNode(RuntimeCapabilityMaterialization.MaterializedMcpServer server) {
        ObjectNode node = MAPPER.createObjectNode();
        if (server.getTransport() == McpTransport.STDIO) {
            List<String> command = server.getCommand();
            if (!command.isEmpty()) {
                node.put("command", command.get(0));
                ArrayNode args = node.putArray("args");
                for (int i = 1; i < command.size(); i++) {
                    args.add(command.get(i));
                }
            }
            if (!server.getWorkingDirectory().isEmpty()) {
                node.put("cwd", server.getWorkingDirectory());
            }
            return node;
        }
        node.put("serverUrl", server.getEndpoint());
        return node;
    }

    private void copyDirectory(Path sourceDir, Path targetDir) throws IOException {
        createSecureDirectory(targetDir);
        try (Stream<Path> stream = Files.walk(sourceDir)) {
            List<Path> entries = stream.toList();
            for (Path entry : entries) {
                Path relative = sourceDir.relativize(entry);
                Path destination = targetDir.resolve(relative).normalize();
                if (!destination.startsWith(targetDir)) {
                    throw new IllegalStateException("staged Skill path escapes target directory");
                }
                if (Files.isDirectory(entry)) {
                    createSecureDirectory(destination);
                } else if (Files.isRegularFile(entry)) {
                    createSecureDirectory(destination.getParent());
                    Files.copy(entry, destination, StandardCopyOption.REPLACE_EXISTING);
                    applyPermissions(destination, FILE_PERMS);
                }
            }
        }
    }

    private void createSecureDirectory(Path directory) throws IOException {
        if (directory == null) {
            return;
        }
        Files.createDirectories(directory);
        applyPermissions(directory, DIR_PERMS);
    }

    private void applyPermissions(Path path, Set<PosixFilePermission> permissions) throws IOException {
        try {
            Files.setPosixFilePermissions(path, permissions);
        } catch (UnsupportedOperationException ignored) {
            // 非 POSIX 文件系统由运行账户边界约束。
        }
    }

    /**
     * 单次运行的暂存能力摘要。
     *
     * @since 2026-12-19
     */
    public static final class StagedCapabilities {

        private static final StagedCapabilities EMPTY = new StagedCapabilities(null, "");

        private final String additionalDir;
        private final String promptPrefix;

        private StagedCapabilities(String additionalDir, String promptPrefix) {
            this.additionalDir = additionalDir;
            this.promptPrefix = promptPrefix == null ? "" : promptPrefix;
        }

        static StagedCapabilities empty() {
            return EMPTY;
        }

        public String getAdditionalDir() {
            return additionalDir;
        }

        public String getPromptPrefix() {
            return promptPrefix;
        }

        /**
         * 将 Skill 清单前缀拼在用户 Prompt 之前。
         *
         * @param prompt 原始最终 Prompt
         * @return 拼装后的 Prompt
         */
        public String prependTo(String prompt) {
            String safePrompt = prompt == null ? "" : prompt;
            return promptPrefix.isEmpty() ? safePrompt : promptPrefix + safePrompt;
        }

        /**
         * 将角色全局指令与暂存 Skill 清单依次拼在用户 Prompt 之前。
         *
         * @param prompt 原始最终 Prompt
         * @param developerInstructions 可选角色全局指令
         * @return 拼装后的 Prompt
         */
        public String prependTo(String prompt, String developerInstructions) {
            String body = prependTo(prompt);
            if (developerInstructions == null || developerInstructions.trim().isEmpty()) {
                return body;
            }
            return "<role_instructions>\n" + developerInstructions.trim()
                    + "\n</role_instructions>\n\n" + body;
        }
    }
}
