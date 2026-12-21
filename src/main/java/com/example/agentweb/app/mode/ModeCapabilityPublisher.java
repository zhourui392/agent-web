package com.example.agentweb.app.mode;

import com.example.agentweb.domain.capability.CapabilityArtifactRegistry;
import com.example.agentweb.domain.capability.CommandCatalog;
import com.example.agentweb.domain.capability.CommandDefinition;
import com.example.agentweb.domain.capability.McpServerCatalog;
import com.example.agentweb.domain.capability.McpServerDefinition;
import com.example.agentweb.domain.capability.SkillCatalog;
import com.example.agentweb.domain.capability.SkillDependency;
import com.example.agentweb.domain.capability.SkillPackage;
import com.example.agentweb.domain.mode.ModeCapabilities;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Resolves, validates, and archives capabilities selected by a {@code ChatMode}
 * so later runs can materialize immutable artifacts from {@link CapabilityArtifactRegistry}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class ModeCapabilityPublisher {

    private final CommandCatalog commandCatalog;
    private final SkillCatalog skillCatalog;
    private final McpServerCatalog mcpServerCatalog;
    private final CapabilityArtifactRegistry artifactRegistry;

    /**
     * Constructs the mode capability publisher.
     *
     * @param commandCatalog   command catalog
     * @param skillCatalog     skill catalog
     * @param mcpServerCatalog MCP server catalog
     * @param artifactRegistry immutable artifact registry
     */
    public ModeCapabilityPublisher(CommandCatalog commandCatalog,
                                   SkillCatalog skillCatalog,
                                   McpServerCatalog mcpServerCatalog,
                                   CapabilityArtifactRegistry artifactRegistry) {
        this.commandCatalog = Objects.requireNonNull(commandCatalog, "commandCatalog");
        this.skillCatalog = Objects.requireNonNull(skillCatalog, "skillCatalog");
        this.mcpServerCatalog = Objects.requireNonNull(mcpServerCatalog, "mcpServerCatalog");
        this.artifactRegistry = Objects.requireNonNull(artifactRegistry, "artifactRegistry");
    }

    /**
     * Validates, archives, and normalizes hashes for every capability attached to a mode.
     *
     * @param raw candidate mode capabilities
     * @return capabilities with canonical hashes backed by archived artifacts
     */
    public ModeCapabilities resolveAndArchive(ModeCapabilities raw) {
        if (raw == null || (raw.getCommands().isEmpty()
                && raw.getSkills().isEmpty()
                && raw.getMcpServers().isEmpty())) {
            return raw == null ? ModeCapabilities.empty() : raw;
        }
        List<ModeCapabilities.CommandRef> commands = resolveAndArchiveCommands(raw.getCommands());
        List<ModeCapabilities.SkillRef> skills = resolveAndArchiveSkills(raw.getSkills());
        List<ModeCapabilities.McpServerRef> mcpServers = resolveAndArchiveMcps(raw.getMcpServers());
        return new ModeCapabilities(commands, skills, mcpServers);
    }

    private List<ModeCapabilities.CommandRef> resolveAndArchiveCommands(
            List<ModeCapabilities.CommandRef> refs) {
        if (refs.isEmpty()) {
            return List.of();
        }
        List<CommandDefinition> catalog = commandCatalog.discover();
        List<ModeCapabilities.CommandRef> result = new ArrayList<>(refs.size());
        for (ModeCapabilities.CommandRef ref : refs) {
            CommandDefinition def = findCommand(catalog, ref.getIdentifier(), ref.getVersion());
            artifactRegistry.archiveCommand(def);
            result.add(new ModeCapabilities.CommandRef(
                    def.getIdentifier(), def.getVersion(), def.getContentHash(), ref.getSortOrder()));
        }
        return result;
    }

    private List<ModeCapabilities.SkillRef> resolveAndArchiveSkills(
            List<ModeCapabilities.SkillRef> refs) {
        if (refs.isEmpty()) {
            return List.of();
        }
        List<SkillPackage> catalog = skillCatalog.discover();
        Map<String, SkillPackage> selected = new HashMap<>();
        List<ModeCapabilities.SkillRef> result = new ArrayList<>(refs.size());
        for (ModeCapabilities.SkillRef ref : refs) {
            SkillPackage pkg = findSkill(catalog, ref.getIdentifier(), ref.getVersion());
            selected.put(pkg.getManifest().getId(), pkg);
        }
        requireSkillGraphClosed(selected);
        for (SkillPackage pkg : selected.values()) {
            artifactRegistry.archiveSkill(pkg);
        }
        for (ModeCapabilities.SkillRef ref : refs) {
            SkillPackage pkg = selected.get(ref.getIdentifier());
            result.add(new ModeCapabilities.SkillRef(
                    pkg.getManifest().getId(), pkg.getManifest().getVersion(),
                    pkg.getPackageHash(), ref.getSortOrder()));
        }
        return result;
    }

    private List<ModeCapabilities.McpServerRef> resolveAndArchiveMcps(
            List<ModeCapabilities.McpServerRef> refs) {
        if (refs.isEmpty()) {
            return List.of();
        }
        List<McpServerDefinition> catalog = mcpServerCatalog.discover();
        List<ModeCapabilities.McpServerRef> result = new ArrayList<>(refs.size());
        for (ModeCapabilities.McpServerRef ref : refs) {
            McpServerDefinition def = findMcp(catalog, ref.getIdentifier(), ref.getVersion());
            if (def.hasUnsupportedResourceCapability()) {
                throw new IllegalArgumentException(
                        "mode MCP server uses unsupported resource capability: " + def.getId());
            }
            artifactRegistry.archiveMcpServer(def);
            result.add(new ModeCapabilities.McpServerRef(
                    def.getId(), def.getVersion(), def.getConfigurationHash(),
                    def.getMaximumAccess().name(), def.getTransport().name(), ref.getSortOrder()));
        }
        return result;
    }

    private void requireSkillGraphClosed(Map<String, SkillPackage> selected) {
        for (SkillPackage skill : selected.values()) {
            for (SkillDependency dep : skill.getManifest().getDependencies()) {
                SkillPackage resolved = selected.get(dep.getSkillId());
                if (resolved == null || !resolved.getManifest().getVersion().equals(dep.getVersion())) {
                    throw new IllegalArgumentException(
                            "mode skill dependency must use the same version: " + dep.getSkillId());
                }
            }
            for (String conflict : skill.getManifest().getConflicts()) {
                if (selected.containsKey(conflict)) {
                    throw new IllegalArgumentException("mode skills conflict: " + conflict);
                }
            }
        }
    }

    private CommandDefinition findCommand(List<CommandDefinition> catalog, String id, String version) {
        return catalog.stream()
                .filter(c -> c.getIdentifier().equals(id) && c.getVersion().equals(version))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("mode command is unavailable: " + id));
    }

    private SkillPackage findSkill(List<SkillPackage> catalog, String id, String version) {
        return catalog.stream()
                .filter(s -> s.getManifest().getId().equals(id)
                        && s.getManifest().getVersion().equals(version))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("mode skill is unavailable: " + id));
    }

    private McpServerDefinition findMcp(List<McpServerDefinition> catalog, String id, String version) {
        return catalog.stream()
                .filter(m -> m.getId().equals(id) && m.getVersion().equals(version))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("mode MCP server is unavailable: " + id));
    }
}
