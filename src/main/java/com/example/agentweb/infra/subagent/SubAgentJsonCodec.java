package com.example.agentweb.infra.subagent;

import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentCapabilitySelection;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentHookDefinition;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * 子 agent 非秘密配置与执行快照的 JSON 映射。
 *
 * @author zhourui
 * @since 2026-11-07
 */
public final class SubAgentJsonCodec implements SubAgentSnapshotCodec {

    private final ObjectMapper objectMapper;

    /**
     * 构造子 agent JSON 编解码器。
     *
     * @param objectMapper Jackson 映射器
     */
    public SubAgentJsonCodec(ObjectMapper objectMapper) {
        if (objectMapper == null) {
            throw new IllegalArgumentException("sub-agent ObjectMapper is required");
        }
        this.objectMapper = objectMapper;
    }

    @Override
    public String writeConfig(SubAgentDraftConfig config) {
        return write(ConfigDocument.from(config));
    }

    @Override
    public SubAgentDraftConfig readConfig(String json) {
        try {
            ConfigDocument document = objectMapper.readValue(json, ConfigDocument.class);
            return document.toDomain();
        } catch (JsonProcessingException | RuntimeException failure) {
            throw new IllegalStateException("stored sub-agent configuration is invalid", failure);
        }
    }

    @Override
    public String writeSnapshot(String agentId, int revision, String mentionName,
                                String displayName, SubAgentDraftConfig config) {
        return write(SnapshotDocument.from(agentId, revision, mentionName, displayName, config));
    }

    @Override
    public ExecutionSnapshot readSnapshot(String json) {
        try {
            SnapshotDocument document = objectMapper.readValue(json, SnapshotDocument.class);
            if (document.agentId == null || document.revision < 1
                    || document.config == null) {
                throw new IllegalArgumentException("sub-agent execution snapshot is incomplete");
            }
            return new ExecutionSnapshot(document.agentId, document.revision,
                    document.mentionName, document.displayName, document.config.toDomain());
        } catch (JsonProcessingException | RuntimeException failure) {
            throw new IllegalStateException("stored sub-agent execution snapshot is invalid", failure);
        }
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("sub-agent JSON could not be serialized", failure);
        }
    }

    /**
     * 子 agent 配置持久化 JSON 结构。
     *
     * @author zhourui
     * @since 2026-11-07
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static final class ConfigDocument {
        public String mentionName;
        public String displayName;
        public String description;
        public String endpoint;
        public String credentialReference;
        public String model;
        public String reasoningEffort;
        public Integer contextWindowTokens;
        public List<CapabilityDocument> skills = new ArrayList<CapabilityDocument>();
        public List<CapabilityDocument> mcpServers = new ArrayList<CapabilityDocument>();
        public List<HookDocument> hooks = new ArrayList<HookDocument>();
        public String globalPrompt;
        public String workspaceAccess;
        public String agentType;

        private static ConfigDocument from(SubAgentDraftConfig config) {
            ConfigDocument document = new ConfigDocument();
            document.mentionName = config.getMentionName();
            document.displayName = config.getDisplayName();
            document.description = config.getDescription();
            document.endpoint = config.getEndpoint();
            document.credentialReference = config.getCredentialReference();
            document.model = config.getModel();
            document.reasoningEffort = config.getReasoningEffort();
            document.contextWindowTokens = config.getContextWindowTokens();
            document.skills = capabilityDocuments(config.getSkills());
            document.mcpServers = capabilityDocuments(config.getMcpServers());
            document.hooks = hookDocuments(config.getHooks());
            document.globalPrompt = config.getGlobalPrompt();
            document.workspaceAccess = config.getWorkspaceAccess().name();
            document.agentType = config.getAgentType().name();
            return document;
        }

        private SubAgentDraftConfig toDomain() {
            return SubAgentDraftConfig.builder()
                    .agentType(agentType == null || agentType.trim().isEmpty()
                            ? AgentType.CODEX : AgentType.parseKnown(agentType))
                    .mentionName(mentionName)
                    .displayName(displayName)
                    .description(description)
                    .endpoint(endpoint)
                    .credentialReference(credentialReference)
                    .model(model)
                    .reasoningEffort(reasoningEffort)
                    .contextWindowTokens(contextWindowTokens)
                    .skills(capabilitySelections(skills))
                    .mcpServers(capabilitySelections(mcpServers))
                    .hooks(hookDefinitions(hooks))
                    .globalPrompt(globalPrompt)
                    .workspaceAccess(SubAgentWorkspaceAccess.fromStringOrDefault(workspaceAccess))
                    .build();
        }

        private static List<CapabilityDocument> capabilityDocuments(
                List<SubAgentCapabilitySelection> values) {
            List<CapabilityDocument> result = new ArrayList<CapabilityDocument>();
            for (SubAgentCapabilitySelection value : values) {
                result.add(new CapabilityDocument(
                        value.getIdentifier(), value.getVersion(), value.isRequired(),
                        value.getArtifactHash()));
            }
            return result;
        }

        private static List<SubAgentCapabilitySelection> capabilitySelections(
                List<CapabilityDocument> values) {
            if (values == null) {
                return List.of();
            }
            List<SubAgentCapabilitySelection> result = new ArrayList<SubAgentCapabilitySelection>();
            for (CapabilityDocument value : values) {
                result.add(new SubAgentCapabilitySelection(
                        value.identifier, value.version, value.required, value.artifactHash));
            }
            return result;
        }

        private static List<HookDocument> hookDocuments(List<SubAgentHookDefinition> values) {
            List<HookDocument> result = new ArrayList<HookDocument>();
            for (SubAgentHookDefinition value : values) {
                result.add(new HookDocument(value.getIdentifier(), value.getEvent(),
                        value.getMatcher(), value.getTimeoutSeconds(), value.getScript()));
            }
            return result;
        }

        private static List<SubAgentHookDefinition> hookDefinitions(List<HookDocument> values) {
            if (values == null) {
                return List.of();
            }
            List<SubAgentHookDefinition> result = new ArrayList<SubAgentHookDefinition>();
            for (HookDocument value : values) {
                result.add(new SubAgentHookDefinition(value.identifier, value.event,
                        value.matcher, value.timeoutSeconds, value.script));
            }
            return result;
        }
    }

    /**
     * 能力引用 JSON 文档。
     *
     * @author zhourui
     * @since 2026-11-07
     */
    public static final class CapabilityDocument {
        public String identifier;
        public String version;
        public boolean required;
        public String artifactHash;

        /** 无参构造供 Jackson 反序列化。 */
        public CapabilityDocument() {
        }

        private CapabilityDocument(String identifier, String version, boolean required,
                                   String artifactHash) {
            this.identifier = identifier;
            this.version = version;
            this.required = required;
            this.artifactHash = artifactHash;
        }
    }

    /**
     * Hook 定义 JSON 文档。
     *
     * @author zhourui
     * @since 2026-11-07
     */
    public static final class HookDocument {
        public String identifier;
        public String event;
        public String matcher;
        public int timeoutSeconds;
        public String script;

        /** 无参构造供 Jackson 反序列化。 */
        public HookDocument() {
        }

        private HookDocument(String identifier, String event, String matcher,
                             int timeoutSeconds, String script) {
            this.identifier = identifier;
            this.event = event;
            this.matcher = matcher;
            this.timeoutSeconds = timeoutSeconds;
            this.script = script;
        }
    }

    /**
     * 执行快照 JSON 文档。
     *
     * @author zhourui
     * @since 2026-11-07
     */
    public static final class SnapshotDocument {
        public String agentId;
        public int revision;
        public String mentionName;
        public String displayName;
        public ConfigDocument config;

        /** 无参构造供 Jackson 反序列化。 */
        public SnapshotDocument() {
        }

        private static SnapshotDocument from(String agentId, int revision,
                                             String mentionName, String displayName,
                                             SubAgentDraftConfig config) {
            SnapshotDocument document = new SnapshotDocument();
            document.agentId = agentId;
            document.revision = revision;
            document.mentionName = mentionName;
            document.displayName = displayName;
            document.config = ConfigDocument.from(config);
            return document;
        }
    }
}
