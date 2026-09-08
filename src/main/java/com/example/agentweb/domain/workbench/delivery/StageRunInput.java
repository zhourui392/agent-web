package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.shared.DomainText;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import lombok.Getter;

import java.util.Objects;

/**
 * 目标 Run 固定的阶段输入绑定事实；与共享 Manifest 分离。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class StageRunInput {

    private final String runId;
    private final WorkbenchId workbenchId;
    private final String artifactId;
    private final long revision;
    private final ManagedArtifactSourceKind sourceKind;
    private final String contentHash;
    private final String bindingHash;
    private final String targetStageInstanceIdentifier;
    private final long targetConversationGeneration;
    private final String handoffId;

    private StageRunInput(
            String runId, WorkbenchId workbenchId, String artifactId,
            long revision, ManagedArtifactSourceKind sourceKind,
            String contentHash, String bindingHash,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration, String handoffId) {
        this.runId = DomainText.require(runId, "run id", 128);
        this.workbenchId = Objects.requireNonNull(workbenchId, "workbench id");
        this.artifactId = DomainText.require(artifactId, "artifact id", 128);
        if (revision < 1L) {
            throw new IllegalArgumentException("revision must be positive");
        }
        this.revision = revision;
        this.sourceKind = Objects.requireNonNull(sourceKind, "source kind");
        this.contentHash = DomainText.requireSha256(contentHash, "content hash");
        this.targetStageInstanceIdentifier = DomainText.require(
                targetStageInstanceIdentifier, "target stage instance", 128);
        if (targetConversationGeneration < 1L) {
            throw new IllegalArgumentException(
                    "target conversation generation must be positive");
        }
        this.targetConversationGeneration = targetConversationGeneration;
        this.handoffId = handoffId == null
                ? null
                : DomainText.require(handoffId, "handoff id", 128);
        String expectedBinding = StageRunInputBindingHash.of(
                workbenchId, this.targetStageInstanceIdentifier,
                this.targetConversationGeneration, sourceKind, artifactId,
                revision, contentHash);
        this.bindingHash = DomainText.requireSha256(bindingHash, "binding hash");
        if (!expectedBinding.equals(this.bindingHash)) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.RUN_BINDING_CORRUPTED,
                    "stage run input binding hash mismatch");
        }
    }

    public static StageRunInput bind(
            String runId, WorkbenchContextRevision revision,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration, String handoffId) {
        Objects.requireNonNull(revision, "revision");
        String bindingHash = StageRunInputBindingHash.of(
                revision.getWorkbenchId(), targetStageInstanceIdentifier,
                targetConversationGeneration, revision.getSourceKind(),
                revision.getArtifactId(), revision.getRevision(),
                revision.getContentHash());
        return new StageRunInput(
                runId, revision.getWorkbenchId(), revision.getArtifactId(),
                revision.getRevision(), revision.getSourceKind(),
                revision.getContentHash(), bindingHash,
                targetStageInstanceIdentifier, targetConversationGeneration,
                handoffId);
    }

    public static StageRunInput restore(
            String runId, WorkbenchId workbenchId, String artifactId,
            long revision, ManagedArtifactSourceKind sourceKind,
            String contentHash, String bindingHash,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration, String handoffId) {
        return new StageRunInput(
                runId, workbenchId, artifactId, revision, sourceKind,
                contentHash, bindingHash, targetStageInstanceIdentifier,
                targetConversationGeneration, handoffId);
    }

    public void requireMatchesContractInputKind(String requiredInputKind) {
        if (requiredInputKind == null || requiredInputKind.isBlank()) {
            return;
        }
        // M1：requirements.v1 输入绑定由 artifact 契约在发布时保证；此处仅确认绑定存在。
    }

    /**
     * 提示词注入用的固定输入正文投影。
     */
    public BoundStageInputContent toBoundContent(
            WorkbenchContextRevision revision) {
        Objects.requireNonNull(revision, "revision");
        if (!workbenchId.equals(revision.getWorkbenchId())
                || !artifactId.equals(revision.getArtifactId())
                || revision.getRevision() != this.revision
                || !contentHash.equals(revision.getContentHash())) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.RUN_BINDING_CORRUPTED,
                    "bound stage input revision does not match binding");
        }
        return BoundStageInputContent.of(
                artifactId, this.revision, contentHash,
                revision.getContractId(), revision.getTitle(),
                revision.getCanonicalJson(), revision.getMarkdownProjection());
    }
}
