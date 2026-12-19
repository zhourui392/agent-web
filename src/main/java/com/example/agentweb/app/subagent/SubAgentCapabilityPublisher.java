package com.example.agentweb.app.subagent;

import com.example.agentweb.domain.capability.CapabilityArtifactRegistry;
import com.example.agentweb.domain.capability.McpServerCatalog;
import com.example.agentweb.domain.capability.McpServerDefinition;
import com.example.agentweb.domain.capability.SkillCatalog;
import com.example.agentweb.domain.capability.SkillDependency;
import com.example.agentweb.domain.capability.SkillPackage;
import com.example.agentweb.domain.subagent.SubAgentCapabilitySelection;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 发布前重验并归档子 agent 选中的 Skill 与 MCP。
 *
 * @author zhourui
 * @since 2026-11-07
 */
@Component
public class SubAgentCapabilityPublisher {

    private final SkillCatalog skillCatalog;
    private final McpServerCatalog mcpServerCatalog;
    private final CapabilityArtifactRegistry artifactRegistry;

    /**
     * 构造能力归档器。
     *
     * @param skillCatalog Skill 目录
     * @param mcpServerCatalog MCP Server 目录
     * @param artifactRegistry 归档制品仓储
     */
    public SubAgentCapabilityPublisher(
            SkillCatalog skillCatalog, McpServerCatalog mcpServerCatalog,
            CapabilityArtifactRegistry artifactRegistry) {
        this.skillCatalog = Objects.requireNonNull(skillCatalog, "skillCatalog");
        this.mcpServerCatalog = Objects.requireNonNull(mcpServerCatalog, "mcpServerCatalog");
        this.artifactRegistry = Objects.requireNonNull(artifactRegistry, "artifactRegistry");
    }

    /**
     * 校验并归档配置引用的能力包。
     *
     * @param config 子 agent 配置
     */
    public void validateAndArchive(SubAgentDraftConfig config) {
        resolveAndArchive(config);
    }

    /**
     * 重验并归档配置引用的能力包，返回回填制品哈希后的不可变配置（保留 {@code workspaceAccess}）。
     *
     * @param config 子 agent 配置
     * @return 回填制品哈希后的配置
     */
    public SubAgentDraftConfig resolveAndArchive(SubAgentDraftConfig config) {
        Map<String, SkillPackage> selectedSkills = resolveSkills(config);
        requireSkillGraphClosed(selectedSkills);
        for (SkillPackage skill : selectedSkills.values()) {
            artifactRegistry.archiveSkill(skill);
        }
        List<SubAgentCapabilitySelection> resolvedSkills = new ArrayList<SubAgentCapabilitySelection>();
        for (SubAgentCapabilitySelection selection : config.getSkills()) {
            SkillPackage skill = selectedSkills.get(selection.getIdentifier());
            resolvedSkills.add(selection.withArtifactHash(skill.getPackageHash()));
        }
        List<SubAgentCapabilitySelection> resolvedMcp = new ArrayList<SubAgentCapabilitySelection>();
        String runtimeName = config.getAgentType().name();
        for (SubAgentCapabilitySelection selection : config.getMcpServers()) {
            McpServerDefinition definition = findMcp(selection);
            if (!definition.getCompatibleRuntimes().contains(runtimeName)
                    || definition.hasUnsupportedResourceCapability()) {
                throw new IllegalArgumentException(
                        "sub-agent MCP is incompatible with " + runtimeName + ": "
                                + selection.getIdentifier());
            }
            artifactRegistry.archiveMcpServer(definition);
            resolvedMcp.add(selection.withArtifactHash(definition.getConfigurationHash()));
        }
        return config.toBuilder()
                .skills(resolvedSkills)
                .mcpServers(resolvedMcp)
                .build();
    }

    private Map<String, SkillPackage> resolveSkills(SubAgentDraftConfig config) {
        Map<String, SkillPackage> result = new HashMap<String, SkillPackage>();
        String runtimeName = config.getAgentType().name();
        for (SubAgentCapabilitySelection selection : config.getSkills()) {
            SkillPackage skill = skillCatalog.discover().stream()
                    .filter(value -> value.getManifest().getId().equals(selection.getIdentifier())
                            && value.getManifest().getVersion().equals(selection.getVersion()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "sub-agent Skill is unavailable: " + selection.getIdentifier()));
            if (!skill.getManifest().getCompatibleRuntimes().contains(runtimeName)) {
                throw new IllegalArgumentException(
                        "sub-agent Skill is incompatible with " + runtimeName + ": "
                                + selection.getIdentifier());
            }
            result.put(selection.getIdentifier(), skill);
        }
        return result;
    }

    private void requireSkillGraphClosed(Map<String, SkillPackage> selected) {
        for (SkillPackage skill : selected.values()) {
            for (SkillDependency dependency : skill.getManifest().getDependencies()) {
                SkillPackage resolved = selected.get(dependency.getSkillId());
                if (resolved == null || !resolved.getManifest().getVersion()
                        .equals(dependency.getVersion())) {
                    throw new IllegalArgumentException(
                            "sub-agent Skill dependency must use the same version: "
                                    + dependency.getSkillId());
                }
            }
            for (String conflict : skill.getManifest().getConflicts()) {
                if (selected.containsKey(conflict)) {
                    throw new IllegalArgumentException(
                            "sub-agent Skills conflict: " + conflict);
                }
            }
        }
    }

    private McpServerDefinition findMcp(SubAgentCapabilitySelection selection) {
        return mcpServerCatalog.discover().stream()
                .filter(value -> value.getId().equals(selection.getIdentifier())
                        && value.getVersion().equals(selection.getVersion()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "sub-agent MCP is unavailable: " + selection.getIdentifier()));
    }
}
