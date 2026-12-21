package com.example.agentweb.app.subagent;

import com.example.agentweb.domain.capability.CapabilityArtifactRegistry;
import com.example.agentweb.domain.capability.McpServerDefinition;
import com.example.agentweb.domain.capability.RejectedCapability;
import com.example.agentweb.domain.capability.CapabilityAccess;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.capability.ResolvedMcpServerBinding;
import com.example.agentweb.domain.capability.ResolvedSkillBinding;
import com.example.agentweb.domain.capability.SkillDependency;
import com.example.agentweb.domain.capability.SkillPackage;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentCapabilitySelection;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 从已归档精确版本组装子 agent 的 Runtime 能力绑定。
 *
 * @author alex
 * @since 2026-11-07
 */
@Component
public class SubAgentCapabilityBindingResolver {

    private static final String POLICY_VERSION = "sub-agent-policy@1";
    private static final String SKILL_SOURCE = "SUB_AGENT_ARTIFACT";

    private final CapabilityArtifactRegistry artifactRegistry;
    private final String runtimeCompatibility;

    public SubAgentCapabilityBindingResolver(
            CapabilityArtifactRegistry artifactRegistry,
            @Value("${agent.runtime.compatibility-matrix-version}") String runtimeCompatibility) {
        this.artifactRegistry = artifactRegistry;
        this.runtimeCompatibility = runtimeCompatibility;
    }

    public ResolvedCapabilityBinding resolve(String agentId, int revision,
                                             String configurationHash,
                                             SubAgentDraftConfig config,
                                             ResolvedCapabilityBinding parentBinding,
                                             java.util.Set<String> requiredSkillIds,
                                             java.util.Set<String> requiredMcpServerIds) {
        ResolvedCapabilityBinding agentBinding = buildAgentBinding(
                agentId, revision, configurationHash, config);
        return constrainByParent(agentBinding, parentBinding,
                requiredSkillIds == null ? Collections.emptySet() : requiredSkillIds,
                requiredMcpServerIds == null
                        ? Collections.emptySet() : requiredMcpServerIds);
    }

    /**
     * Resolves a dynamic delegation role's own published capability binding without
     * intersecting against the master session's bound skills or MCP servers.
     *
     * @param agentId           role agent ID
     * @param revision          published revision number
     * @param configurationHash frozen configuration hash
     * @param config            frozen role configuration
     * @return immutable capability binding containing the role's archived skills and MCPs
     */
    public ResolvedCapabilityBinding resolveForDelegation(String agentId, int revision,
                                                          String configurationHash,
                                                          SubAgentDraftConfig config) {
        return buildAgentBinding(agentId, revision, configurationHash, config);
    }

    private ResolvedCapabilityBinding buildAgentBinding(String agentId, int revision,
                                                        String configurationHash,
                                                        SubAgentDraftConfig config) {
        Map<String, SkillPackage> skills = resolveSkills(config);
        List<ResolvedSkillBinding> skillBindings = new ArrayList<ResolvedSkillBinding>();
        for (SkillPackage skill : skills.values()) {
            skillBindings.add(new ResolvedSkillBinding(
                    skill.getManifest().getId(), skill.getManifest().getVersion(),
                    SKILL_SOURCE, skill.getPackageHash(),
                    skill.getManifest().getTrustSource().name()));
        }
        List<ResolvedMcpServerBinding> mcpBindings =
                new ArrayList<ResolvedMcpServerBinding>();
        String runtimeName = config.getAgentType().name();
        for (SubAgentCapabilitySelection selection : config.getMcpServers()) {
            McpServerDefinition definition = artifactRegistry.requireMcpServer(
                    selection.getIdentifier(), selection.getVersion(),
                    selection.getArtifactHash());
            if (!definition.getCompatibleRuntimes().contains(runtimeName)
                    || definition.hasUnsupportedResourceCapability()) {
                throw new IllegalStateException(
                        "archived sub-agent MCP is incompatible with " + runtimeName);
            }
            mcpBindings.add(new ResolvedMcpServerBinding(
                    definition.getId(), definition.getVersion(),
                    definition.getConfigurationHash(), definition.getMaximumAccess(),
                    definition.getTransport().name()));
        }
        String runtimePrefix = config.getAgentType() == AgentType.ANTIGRAVITY
                ? "antigravity-cli/" : "codex-cli/";
        return ResolvedCapabilityBinding.resolve(
                POLICY_VERSION, "sub-agent/" + agentId, String.valueOf(revision),
                configurationHash, Collections.emptyList(), skillBindings,
                mcpBindings, Collections.<RejectedCapability>emptyList(),
                runtimePrefix + runtimeCompatibility);
    }

    private ResolvedCapabilityBinding constrainByParent(
            ResolvedCapabilityBinding agent,
            ResolvedCapabilityBinding parent,
            java.util.Set<String> requiredSkillIds,
            java.util.Set<String> requiredMcpServerIds) {
        if (parent == null) {
            if (!requiredSkillIds.isEmpty() || !requiredMcpServerIds.isEmpty()) {
                throw new IllegalStateException(
                        "parent capability requirements are unavailable");
            }
            return agent;
        }
        Map<String, ResolvedSkillBinding> agentSkills = new HashMap<String, ResolvedSkillBinding>();
        for (ResolvedSkillBinding skill : agent.getSkills()) {
            agentSkills.put(skill.getId(), skill);
        }
        java.util.Set<String> parentSkillIds = new java.util.HashSet<String>();
        for (ResolvedSkillBinding parentSkill : parent.getSkills()) {
            parentSkillIds.add(parentSkill.getId());
        }
        if (!parentSkillIds.containsAll(requiredSkillIds)) {
            throw new IllegalStateException(
                    "parent required Skills are not present in its capability binding");
        }
        List<ResolvedSkillBinding> allowedSkills = new ArrayList<ResolvedSkillBinding>();
        for (ResolvedSkillBinding parentSkill : parent.getSkills()) {
            ResolvedSkillBinding skill = agentSkills.get(parentSkill.getId());
            if (skill == null || !skill.getVersion().equals(parentSkill.getVersion())
                    || !skill.getPackageHash().equals(parentSkill.getPackageHash())) {
                if (requiredSkillIds.contains(parentSkill.getId())) {
                    throw new IllegalStateException(
                            "sub-agent does not provide the required parent Skill: "
                                    + parentSkill.getId());
                }
                continue;
            }
            allowedSkills.add(skill);
        }
        if (!agentSkills.keySet().containsAll(requiredSkillIds)) {
            throw new IllegalStateException(
                    "sub-agent does not provide all required Skills");
        }
        Map<String, ResolvedMcpServerBinding> agentMcp = new HashMap<String, ResolvedMcpServerBinding>();
        for (ResolvedMcpServerBinding mcp : agent.getMcpServers()) {
            agentMcp.put(mcp.getId(), mcp);
        }
        java.util.Set<String> parentMcpIds = new java.util.HashSet<String>();
        for (ResolvedMcpServerBinding parentMcp : parent.getMcpServers()) {
            parentMcpIds.add(parentMcp.getId());
        }
        if (!parentMcpIds.containsAll(requiredMcpServerIds)) {
            throw new IllegalStateException(
                    "parent required MCP Servers are not present in its capability binding");
        }
        List<ResolvedMcpServerBinding> allowedMcp = new ArrayList<ResolvedMcpServerBinding>();
        for (ResolvedMcpServerBinding parentMcp : parent.getMcpServers()) {
            ResolvedMcpServerBinding mcp = agentMcp.get(parentMcp.getId());
            if (mcp == null || !mcp.getVersion().equals(parentMcp.getVersion())
                    || !mcp.getDefinitionHash().equals(parentMcp.getDefinitionHash())) {
                if (requiredMcpServerIds.contains(parentMcp.getId())) {
                    throw new IllegalStateException(
                            "sub-agent does not provide the required parent MCP Server: "
                                    + parentMcp.getId());
                }
                continue;
            }
            CapabilityAccess access = mcp.getAccess() == CapabilityAccess.WRITE
                    && parentMcp.getAccess() == CapabilityAccess.READ
                    ? CapabilityAccess.READ : mcp.getAccess();
            allowedMcp.add(new ResolvedMcpServerBinding(
                    mcp.getId(), mcp.getVersion(), mcp.getDefinitionHash(),
                    access, mcp.getTransport()));
        }
        if (!agentMcp.keySet().containsAll(requiredMcpServerIds)) {
            throw new IllegalStateException(
                    "sub-agent does not provide all required MCP Servers");
        }
        return ResolvedCapabilityBinding.resolve(
                agent.getPolicyVersion(), agent.getProfileId(), agent.getProfileVersion(),
                agent.getProfileHash(), Collections.emptyList(), allowedSkills,
                allowedMcp, Collections.<RejectedCapability>emptyList(),
                agent.getRuntimeCompatibility());
    }

    private Map<String, SkillPackage> resolveSkills(SubAgentDraftConfig config) {
        Map<String, SkillPackage> result = new HashMap<String, SkillPackage>();
        String runtimeName = config.getAgentType().name();
        for (SubAgentCapabilitySelection selection : config.getSkills()) {
            SkillPackage skill = artifactRegistry.requireSkill(
                    selection.getIdentifier(), selection.getVersion(),
                    selection.getArtifactHash());
            if (!skill.getManifest().getCompatibleRuntimes().contains(runtimeName)) {
                throw new IllegalStateException(
                        "archived sub-agent Skill is incompatible with " + runtimeName);
            }
            result.put(selection.getIdentifier(), skill);
        }
        for (SkillPackage skill : result.values()) {
            for (SkillDependency dependency : skill.getManifest().getDependencies()) {
                SkillPackage resolved = result.get(dependency.getSkillId());
                if (resolved == null || !resolved.getManifest().getVersion()
                        .equals(dependency.getVersion())) {
                    throw new IllegalStateException(
                            "archived sub-agent Skill dependency is incomplete");
                }
            }
        }
        return result;
    }

}
