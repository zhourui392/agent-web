package com.example.agentweb.domain.workbench.stage;

import com.example.agentweb.domain.capability.CapabilityAccess;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.shared.DomainText;
import com.example.agentweb.domain.workbench.RunMode;
import lombok.Getter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * 可反复保存但尚未发布的 Stage 配置内容。
 *
 * <p>{@code workbench-stage-draft@1} 不含执行默认值与交付契约；
 * {@code @2} 在原有字段后显式 framing 二者（缺省与空对象不等价）。</p>
 *
 * @author alex
 * @since 2026-08-05
 */
@Getter
public final class WorkbenchStageDraftContent {

    public static final String HASH_SCHEMA_V1 = "workbench-stage-draft@1";
    public static final String HASH_SCHEMA_V2 = "workbench-stage-draft@2";

    private static final int MAX_COMMANDS = 100;
    private static final int MAX_SKILLS = 100;
    private static final int MAX_MCP_SERVERS = 50;

    private final String hashSchema;
    private final int sequenceNumber;
    private final String displayName;
    private final String description;
    private final String stageRules;
    private final Set<RunMode> allowedRunModes;
    private final List<StageCommandSelection> commandSelections;
    private final List<StageSkillSelection> skillSelections;
    private final List<StageMcpServerSelection> mcpServerSelections;
    private final StageExecutionDefaults executionDefaults;
    private final StageDeliveryContract deliveryContract;
    private final String draftHash;

    private WorkbenchStageDraftContent(
            String hashSchema, int sequenceNumber, String displayName,
            String description, String stageRules, Set<RunMode> allowedRunModes,
            List<StageCommandSelection> commandSelections,
            List<StageSkillSelection> skillSelections,
            List<StageMcpServerSelection> mcpServerSelections,
            StageExecutionDefaults executionDefaults,
            StageDeliveryContract deliveryContract) {
        if (sequenceNumber < 1) {
            throw invalid("Stage sequence number must be positive");
        }
        this.hashSchema = normalizeSchema(
                hashSchema, executionDefaults, deliveryContract);
        this.sequenceNumber = sequenceNumber;
        this.displayName = DomainText.require(displayName, "Stage display name", 120);
        this.description = normalizeDescription(description);
        this.stageRules = DomainText.require(stageRules, "Stage rules", 32 * 1024);
        this.allowedRunModes = runModes(allowedRunModes);
        this.commandSelections = selections(commandSelections,
                StageCommandSelection::getIdentifier, MAX_COMMANDS, "Stage Commands");
        this.skillSelections = selections(skillSelections,
                StageSkillSelection::getIdentifier, MAX_SKILLS, "Stage Skills");
        this.mcpServerSelections = selections(mcpServerSelections,
                StageMcpServerSelection::getIdentifier, MAX_MCP_SERVERS,
                "Stage MCP Servers");
        this.executionDefaults = executionDefaults;
        this.deliveryContract = deliveryContract;
        if (this.executionDefaults != null) {
            try {
                this.executionDefaults.requireAllowedBy(this.allowedRunModes);
            } catch (IllegalArgumentException failure) {
                throw invalid(failure.getMessage());
            }
        }
        this.draftHash = calculateDraftHash();
    }

    private String normalizeDescription(String source) {
        if (source == null || source.trim().isEmpty()) {
            return "";
        }
        return DomainText.require(source, "Stage description", 2000);
    }

    /**
     * 旧形态草稿：{@code workbench-stage-draft@1}，不含新增字段。
     */
    public static WorkbenchStageDraftContent create(
            int sequenceNumber, String displayName, String description,
            String stageRules, Set<RunMode> allowedRunModes,
            List<StageCommandSelection> commandSelections,
            List<StageSkillSelection> skillSelections,
            List<StageMcpServerSelection> mcpServerSelections) {
        return new WorkbenchStageDraftContent(
                HASH_SCHEMA_V1, sequenceNumber, displayName, description,
                stageRules, allowedRunModes, commandSelections, skillSelections,
                mcpServerSelections, null, null);
    }

    /**
     * 新写入草稿：统一 {@code workbench-stage-draft@2}，缺省字段显式为 null。
     */
    public static WorkbenchStageDraftContent create(
            int sequenceNumber, String displayName, String description,
            String stageRules, Set<RunMode> allowedRunModes,
            List<StageCommandSelection> commandSelections,
            List<StageSkillSelection> skillSelections,
            List<StageMcpServerSelection> mcpServerSelections,
            StageExecutionDefaults executionDefaults,
            StageDeliveryContract deliveryContract) {
        return new WorkbenchStageDraftContent(
                HASH_SCHEMA_V2, sequenceNumber, displayName, description,
                stageRules, allowedRunModes, commandSelections, skillSelections,
                mcpServerSelections, executionDefaults, deliveryContract);
    }

    /**
     * 按持久化 schema 恢复；未知版本、{@code @1} 夹带新字段均拒绝。
     */
    public static WorkbenchStageDraftContent restore(
            String hashSchema, int sequenceNumber, String displayName,
            String description, String stageRules, Set<RunMode> allowedRunModes,
            List<StageCommandSelection> commandSelections,
            List<StageSkillSelection> skillSelections,
            List<StageMcpServerSelection> mcpServerSelections,
            StageExecutionDefaults executionDefaults,
            StageDeliveryContract deliveryContract) {
        String normalized = hashSchema == null || hashSchema.trim().isEmpty()
                ? HASH_SCHEMA_V1 : hashSchema.trim();
        if (HASH_SCHEMA_V1.equals(normalized)) {
            if (executionDefaults != null || deliveryContract != null) {
                throw invalid("workbench-stage-draft@1 must not carry new fields");
            }
            return create(sequenceNumber, displayName, description, stageRules,
                    allowedRunModes, commandSelections, skillSelections,
                    mcpServerSelections);
        }
        if (HASH_SCHEMA_V2.equals(normalized)) {
            return create(sequenceNumber, displayName, description, stageRules,
                    allowedRunModes, commandSelections, skillSelections,
                    mcpServerSelections, executionDefaults, deliveryContract);
        }
        throw invalid("unsupported Stage Draft schema: " + normalized);
    }

    public void requireResolvedCapabilities(ResolvedStageCapabilities resolved) {
        if (resolved == null
                || !commandSelectionsMatch(resolved.getCommands())
                || !skillSelectionsMatch(resolved.getSkills())
                || !mcpSelectionsMatch(resolved.getMcpServers())) {
            throw new StageCatalogException(
                    "WORKBENCH_STAGE_CAPABILITY_UNAVAILABLE",
                    "resolved capabilities do not match Stage Draft selections");
        }
        boolean readOnly = allowedRunModes.stream().noneMatch(RunMode::modifiesWorkspace);
        if (readOnly && resolved.getMcpServers().stream()
                .anyMatch(reference -> reference.getMaximumAccess()
                        == CapabilityAccess.WRITE)) {
            throw new StageCatalogException(
                    "WORKBENCH_STAGE_RUNTIME_INCOMPATIBLE",
                    "read-only Stage cannot select a write MCP Server");
        }
    }

    private boolean commandSelectionsMatch(List<StageCommandReference> references) {
        if (commandSelections.size() != references.size()) {
            return false;
        }
        for (int index = 0; index < commandSelections.size(); index++) {
            StageCommandSelection selected = commandSelections.get(index);
            StageCommandReference resolved = references.get(index);
            if (!selected.getIdentifier().equals(resolved.getIdentifier())
                    || !selected.getVersion().equals(resolved.getVersion())) {
                return false;
            }
        }
        return true;
    }

    private boolean skillSelectionsMatch(List<StageSkillReference> references) {
        if (skillSelections.size() != references.size()) {
            return false;
        }
        for (int index = 0; index < skillSelections.size(); index++) {
            StageSkillSelection selected = skillSelections.get(index);
            StageSkillReference resolved = references.get(index);
            if (!selected.getIdentifier().equals(resolved.getIdentifier())
                    || !selected.getVersion().equals(resolved.getVersion())
                    || selected.isRequired() != resolved.isRequired()) {
                return false;
            }
        }
        return true;
    }

    private boolean mcpSelectionsMatch(List<StageMcpServerReference> references) {
        if (mcpServerSelections.size() != references.size()) {
            return false;
        }
        for (int index = 0; index < mcpServerSelections.size(); index++) {
            StageMcpServerSelection selected = mcpServerSelections.get(index);
            StageMcpServerReference resolved = references.get(index);
            if (!selected.getIdentifier().equals(resolved.getIdentifier())
                    || !selected.getVersion().equals(resolved.getVersion())
                    || selected.isRequired() != resolved.isRequired()) {
                return false;
            }
        }
        return true;
    }

    private Set<RunMode> runModes(Set<RunMode> source) {
        if (source == null || source.isEmpty()) {
            throw invalid("Stage allowed Run Modes must not be empty");
        }
        for (RunMode mode : source) {
            if (mode == null) {
                throw invalid("Stage allowed Run Modes must not contain null");
            }
        }
        return Collections.unmodifiableSet(new TreeSet<RunMode>(source));
    }

    private <T> List<T> selections(
            List<T> source, Function<T, String> identifier,
            int maximumSize, String name) {
        if (source == null || source.size() > maximumSize) {
            throw invalid(name + " exceed the allowed selection limit");
        }
        List<T> copy = new ArrayList<T>(source);
        for (T selection : copy) {
            if (selection == null) {
                throw invalid(name + " must not contain null");
            }
        }
        copy.sort(Comparator.comparing(identifier));
        Set<String> identifiers = new HashSet<String>();
        for (T selection : copy) {
            if (!identifiers.add(identifier.apply(selection))) {
                throw invalid(name + " must use unique identifiers");
            }
        }
        return Collections.unmodifiableList(copy);
    }

    private String calculateDraftHash() {
        StringBuilder canonical = new StringBuilder();
        CanonicalHashing.appendFramed(canonical, "schema", hashSchema);
        CanonicalHashing.appendFramed(canonical, "sequenceNumber", sequenceNumber);
        CanonicalHashing.appendFramed(canonical, "displayName", displayName);
        CanonicalHashing.appendFramed(canonical, "description", description);
        CanonicalHashing.appendFramed(canonical, "stageRules", stageRules);
        for (RunMode mode : allowedRunModes) {
            CanonicalHashing.appendFramed(canonical, "runMode", mode.name());
        }
        for (StageCommandSelection command : commandSelections) {
            appendSelection(canonical, "command", command.getIdentifier(),
                    command.getVersion(), false);
        }
        for (StageSkillSelection skill : skillSelections) {
            appendSelection(canonical, "skill", skill.getIdentifier(),
                    skill.getVersion(), skill.isRequired());
        }
        for (StageMcpServerSelection mcpServer : mcpServerSelections) {
            appendSelection(canonical, "mcp", mcpServer.getIdentifier(),
                    mcpServer.getVersion(), mcpServer.isRequired());
        }
        if (HASH_SCHEMA_V2.equals(hashSchema)) {
            StageExecutionDefaults.appendCanonicalOrAbsent(
                    canonical, executionDefaults);
            StageDeliveryContract.appendCanonicalOrAbsent(
                    canonical, deliveryContract);
        }
        return CanonicalHashing.sha256(canonical.toString());
    }

    private void appendSelection(
            StringBuilder canonical, String kind, String identifier,
            String version, boolean required) {
        CanonicalHashing.appendFramed(canonical, kind + "Identifier", identifier);
        CanonicalHashing.appendFramed(canonical, kind + "Version", version);
        CanonicalHashing.appendFramed(canonical, kind + "Required", required);
    }

    private static String normalizeSchema(
            String hashSchema, StageExecutionDefaults executionDefaults,
            StageDeliveryContract deliveryContract) {
        String normalized = DomainText.require(hashSchema, "Stage Draft schema", 64);
        if (HASH_SCHEMA_V1.equals(normalized)) {
            if (executionDefaults != null || deliveryContract != null) {
                throw invalid("workbench-stage-draft@1 must not carry new fields");
            }
            return HASH_SCHEMA_V1;
        }
        if (HASH_SCHEMA_V2.equals(normalized)) {
            return HASH_SCHEMA_V2;
        }
        throw invalid("unsupported Stage Draft schema: " + normalized);
    }

    private static StageCatalogException invalid(String message) {
        return new StageCatalogException("WORKBENCH_STAGE_DEFINITION_INVALID", message);
    }
}
