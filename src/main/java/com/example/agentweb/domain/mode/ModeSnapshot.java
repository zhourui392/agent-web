package com.example.agentweb.domain.mode;

import com.example.agentweb.domain.shared.CanonicalHashing;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 会话创建时冻结的模式能力快照。
 *
 * <p>序列化为 JSON 存入 {@code chat_session.mode_snapshot}；模式后续编辑不影响
 * 已冻结快照——"会话内能力稳定"不变量由本对象的不可变性表达。</p>
 *
 * @author alex
 * @since 2026-08-20
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public final class ModeSnapshot {

    private final String sourceModeId;
    private final String identifier;
    private final String displayName;
    private final String description;
    private final String defaultPrompt;
    private final String model;
    private final String effort;
    private final List<ModeCapabilities.CommandRef> commands;
    private final List<ModeCapabilities.SkillRef> skills;
    private final List<ModeCapabilities.McpServerRef> mcpServers;
    private OrchestrationPolicy orchestrationPolicy;

    @JsonCreator
    public ModeSnapshot(
            @JsonProperty("sourceModeId") String sourceModeId,
            @JsonProperty("identifier") String identifier,
            @JsonProperty("displayName") String displayName,
            @JsonProperty("description") String description,
            @JsonProperty("defaultPrompt") String defaultPrompt,
            @JsonProperty("model") String model,
            @JsonProperty("effort") String effort,
            @JsonProperty("commands") List<ModeCapabilities.CommandRef> commands,
            @JsonProperty("skills") List<ModeCapabilities.SkillRef> skills,
            @JsonProperty("mcpServers") List<ModeCapabilities.McpServerRef> mcpServers) {
        this.sourceModeId = Objects.requireNonNull(sourceModeId, "sourceModeId");
        this.identifier = Objects.requireNonNull(identifier, "identifier");
        this.displayName = displayName;
        this.description = description;
        this.defaultPrompt = defaultPrompt;
        this.model = model;
        this.effort = effort;
        this.commands = immutable(commands);
        this.skills = immutable(skills);
        this.mcpServers = immutable(mcpServers);
    }

    static ModeSnapshot from(ChatMode mode) {
        ModeCapabilities capabilities = mode.getCapabilities();
        return new ModeSnapshot(mode.getId(), mode.getIdentifier(),
                mode.getDisplayName(), mode.getDescription(),
                mode.getDefaultPrompt(),
                mode.getModel(), mode.getEffort(),
                capabilities.getCommands(), capabilities.getSkills(),
                capabilities.getMcpServers())
                .withOrchestrationPolicy(mode.getOrchestrationPolicy());
    }

    /**
     * 基于当前快照返回附带指定编排策略的不可变副本。
     *
     * @param policy 编排策略，可为 {@code null}
     * @return 新的快照副本
     */
    public ModeSnapshot withOrchestrationPolicy(OrchestrationPolicy policy) {
        ModeSnapshot copy = new ModeSnapshot(
                sourceModeId, identifier, displayName, description,
                defaultPrompt, model, effort,
                commands, skills, mcpServers);
        copy.orchestrationPolicy = policy;
        return copy;
    }

    @JsonSetter("orchestrationPolicy")
    void initOrchestrationPolicy(OrchestrationPolicy policy) {
        this.orchestrationPolicy = policy;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public OrchestrationPolicy getOrchestrationPolicy() {
        return orchestrationPolicy;
    }

    public String getSourceModeId() {
        return sourceModeId;
    }

    public String getIdentifier() {
        return identifier;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }

    public String getDefaultPrompt() {
        return defaultPrompt;
    }

    public String getModel() {
        return model;
    }

    public String getEffort() {
        return effort;
    }

    public List<ModeCapabilities.CommandRef> getCommands() {
        return commands;
    }

    public List<ModeCapabilities.SkillRef> getSkills() {
        return skills;
    }

    public List<ModeCapabilities.McpServerRef> getMcpServers() {
        return mcpServers;
    }

    /**
     * 冻结快照的规范 hash，用作能力绑定重验的 profile hash。
     *
     * <p>无编排策略时不追加额外字符，与一期 {@code mode-snapshot@1} 哈希保持一致。</p>
     */
    public String snapshotHash() {
        StringBuilder canonical = new StringBuilder();
        canonical.append("mode-snapshot@1\n");
        canonical.append(sourceModeId).append('\n')
                .append(identifier).append('\n')
                .append(nullToEmpty(defaultPrompt)).append('\n')
                .append(nullToEmpty(model)).append('\n')
                .append(nullToEmpty(effort)).append('\n');
        appendRefs(canonical, commands);
        appendRefs(canonical, skills);
        for (ModeCapabilities.McpServerRef ref : mcpServers) {
            canonical.append(ref.getIdentifier()).append('\0')
                    .append(ref.getVersion()).append('\0')
                    .append(ref.getContentHash()).append('\0')
                    .append(ref.getMaximumAccess()).append('\0')
                    .append(ref.getTransport()).append('\0')
                    .append(ref.getSortOrder()).append('\n');
        }
        if (orchestrationPolicy != null) {
            orchestrationPolicy.appendCanonical(canonical);
        }
        return CanonicalHashing.sha256(canonical.toString());
    }

    private static void appendRefs(StringBuilder target,
                                   List<? extends ModeCapabilities.CapabilityRef> refs) {
        for (ModeCapabilities.CapabilityRef ref : refs) {
            target.append(ref.getIdentifier()).append('\0')
                    .append(ref.getVersion()).append('\0')
                    .append(ref.getContentHash()).append('\0')
                    .append(ref.getSortOrder()).append('\n');
        }
    }

    private static <T extends ModeCapabilities.CapabilityRef> List<T> immutable(
            List<T> refs) {
        return refs == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(refs));
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
