package com.example.agentweb.interfaces.workbench.admin.dto;

import com.example.agentweb.domain.workbench.RunMode;
import com.example.agentweb.domain.workbench.stage.StageCommandSelection;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import com.example.agentweb.domain.workbench.stage.StageExecutionDefaults;
import com.example.agentweb.domain.workbench.stage.StageMcpServerSelection;
import com.example.agentweb.domain.workbench.stage.StageSkillSelection;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageDraftContent;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Stage Definition Draft 管理请求。
 *
 * @author alex
 * @since 2026-08-05
 */
@Getter
@Setter
public final class StageDefinitionDraftRequest {

    private String definitionIdentifier;
    private Integer sequenceNumber;
    private String displayName;
    private String description;
    private String stageRules;
    private Set<RunMode> allowedRunModes;
    private List<CommandSelectionRequest> commandReferences;
    private List<SkillSelectionRequest> skillReferences;
    private List<McpServerSelectionRequest> mcpServerReferences;
    private ExecutionDefaultsRequest executionDefaults;
    private DeliveryContractRequest deliveryContract;

    public WorkbenchStageDraftContent toDraftContent() {
        if (sequenceNumber == null || commandReferences == null
                || skillReferences == null || mcpServerReferences == null) {
            throw new IllegalArgumentException(
                    "complete Stage Definition Draft request is required");
        }
        return WorkbenchStageDraftContent.create(
                sequenceNumber.intValue(), displayName, description, stageRules,
                allowedRunModes, commandSelections(), skillSelections(),
                mcpServerSelections(), toExecutionDefaults(), toDeliveryContract());
    }

    private StageExecutionDefaults toExecutionDefaults() {
        if (executionDefaults == null) {
            return null;
        }
        return StageExecutionDefaults.of(
                executionDefaults.getRunMode(), executionDefaults.getProfileId(),
                executionDefaults.getModel(), executionDefaults.getReasoningEffort());
    }

    private StageDeliveryContract toDeliveryContract() {
        if (deliveryContract == null) {
            return null;
        }
        return StageDeliveryContract.of(
                deliveryContract.getInputKind(), deliveryContract.getOutputKind());
    }

    private List<StageCommandSelection> commandSelections() {
        List<StageCommandSelection> selections =
                new ArrayList<StageCommandSelection>(commandReferences.size());
        for (CommandSelectionRequest request : commandReferences) {
            if (request == null) {
                throw new IllegalArgumentException(
                        "Stage Command reference must not be null");
            }
            selections.add(new StageCommandSelection(
                    request.getIdentifier(), request.getVersion()));
        }
        return selections;
    }

    private List<StageSkillSelection> skillSelections() {
        List<StageSkillSelection> selections =
                new ArrayList<StageSkillSelection>(skillReferences.size());
        for (SkillSelectionRequest request : skillReferences) {
            if (request == null) {
                throw new IllegalArgumentException(
                        "Stage Skill reference must not be null");
            }
            selections.add(new StageSkillSelection(
                    request.getIdentifier(), request.getVersion(), request.isRequired()));
        }
        return selections;
    }

    private List<StageMcpServerSelection> mcpServerSelections() {
        List<StageMcpServerSelection> selections =
                new ArrayList<StageMcpServerSelection>(mcpServerReferences.size());
        for (McpServerSelectionRequest request : mcpServerReferences) {
            if (request == null) {
                throw new IllegalArgumentException(
                        "Stage MCP Server reference must not be null");
            }
            selections.add(new StageMcpServerSelection(
                    request.getIdentifier(), request.getVersion(), request.isRequired()));
        }
        return selections;
    }

    /**
     * Stage 可选运行默认值请求。
     *
     * @author alex
     * @since 2026-09-08
     */
    @Getter
    @Setter
    public static final class ExecutionDefaultsRequest {
        private RunMode runMode;
        private String profileId;
        private String model;
        private String reasoningEffort;
    }

    /**
     * Stage 可选交付契约请求。
     *
     * @author alex
     * @since 2026-09-08
     */
    @Getter
    @Setter
    public static final class DeliveryContractRequest {
        private String inputKind;
        private String outputKind;
    }

    /**
     * Command 精确版本选择请求。
     *
     * @author alex
     * @since 2026-08-05
     */
    @Getter
    @Setter
    public static final class CommandSelectionRequest {
        private String identifier;
        private String version;
    }

    /**
     * Skill 精确版本选择请求。
     *
     * @author alex
     * @since 2026-08-05
     */
    @Getter
    @Setter
    public static final class SkillSelectionRequest {
        private String identifier;
        private String version;
        private boolean required;
    }

    /**
     * MCP Server 精确版本选择请求。
     *
     * @author alex
     * @since 2026-08-05
     */
    @Getter
    @Setter
    public static final class McpServerSelectionRequest {
        private String identifier;
        private String version;
        private boolean required;
    }
}
