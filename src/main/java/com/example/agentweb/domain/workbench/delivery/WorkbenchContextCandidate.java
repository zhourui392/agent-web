package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.shared.DomainText;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * 自动收集产生的托管成果候选；仅 DRAFT 可发布。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class WorkbenchContextCandidate {

    private final String candidateId;
    private final WorkbenchId workbenchId;
    private final String artifactId;
    private final ManagedArtifactSourceKind sourceKind;
    private final String sourceStageInstanceIdentifier;
    private final String sourceRunId;
    private final String contractId;
    private final String title;
    private final String summary;
    private final String canonicalJson;
    private final String markdownProjection;
    private final String markdownTemplateVersion;
    private final String contentHash;
    private WorkbenchContextCandidateStatus status;
    private long version;
    private final Instant createdAt;

    private WorkbenchContextCandidate(
            String candidateId, WorkbenchId workbenchId, String artifactId,
            ManagedArtifactSourceKind sourceKind,
            String sourceStageInstanceIdentifier, String sourceRunId,
            String contractId, String title, String summary,
            String canonicalJson, String markdownProjection,
            String markdownTemplateVersion, String contentHash,
            WorkbenchContextCandidateStatus status, long version,
            Instant createdAt) {
        this.candidateId = DomainText.require(candidateId, "candidate id", 128);
        this.workbenchId = Objects.requireNonNull(workbenchId, "workbench id");
        this.artifactId = DomainText.require(artifactId, "artifact id", 128);
        this.sourceKind = Objects.requireNonNull(sourceKind, "source kind");
        if (sourceKind != ManagedArtifactSourceKind.MANAGED_ARTIFACT) {
            throw new IllegalArgumentException("M1 only supports MANAGED_ARTIFACT");
        }
        this.sourceStageInstanceIdentifier = DomainText.require(
                sourceStageInstanceIdentifier, "source stage instance", 128);
        this.sourceRunId = DomainText.require(sourceRunId, "source run id", 128);
        this.contractId = DomainText.require(contractId, "contract id", 64);
        this.title = DomainText.require(title, "candidate title", 256);
        this.summary = summary == null ? "" : DomainText.require(summary, "summary", 2048);
        this.canonicalJson = DomainText.require(
                canonicalJson, "canonical json", 64 * 1024);
        this.markdownProjection = DomainText.require(
                markdownProjection, "markdown projection", 64 * 1024);
        this.markdownTemplateVersion = DomainText.require(
                markdownTemplateVersion, "markdown template version", 64);
        String expectedHash = ManagedArtifactContentHash.of(
                this.contractId, this.canonicalJson);
        this.contentHash = DomainText.requireSha256(contentHash, "content hash");
        if (!expectedHash.equals(this.contentHash)) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.DELIVERY_CONTRACT_INVALID,
                    "candidate content hash does not match canonical body");
        }
        this.status = Objects.requireNonNull(status, "candidate status");
        if (version < 0L) {
            throw new IllegalArgumentException("candidate version must not be negative");
        }
        this.version = version;
        this.createdAt = DomainText.requireTime(createdAt, "candidate created at");
    }

    public static WorkbenchContextCandidate collectDraft(
            String candidateId, WorkbenchId workbenchId, String artifactId,
            String sourceStageInstanceIdentifier, String sourceRunId,
            String contractId, String title, String summary,
            String canonicalJson, String markdownProjection,
            String markdownTemplateVersion, Instant createdAt) {
        String contentHash = ManagedArtifactContentHash.of(contractId, canonicalJson);
        return new WorkbenchContextCandidate(
                candidateId, workbenchId, artifactId,
                ManagedArtifactSourceKind.MANAGED_ARTIFACT,
                sourceStageInstanceIdentifier, sourceRunId, contractId,
                title, summary, canonicalJson, markdownProjection,
                markdownTemplateVersion, contentHash,
                WorkbenchContextCandidateStatus.DRAFT, 0L, createdAt);
    }

    /**
     * 用户修订：新 DRAFT 保留源 Run／阶段／成果标识与契约，正文不可原地覆盖。
     */
    public WorkbenchContextCandidate reviseAsDraft(
            String newCandidateId, String title, String summary,
            String canonicalJson, String markdownProjection, Instant createdAt) {
        return collectDraft(
                newCandidateId, workbenchId, artifactId,
                sourceStageInstanceIdentifier, sourceRunId, contractId,
                title, summary, canonicalJson, markdownProjection,
                markdownTemplateVersion, createdAt);
    }

    public static WorkbenchContextCandidate restore(
            String candidateId, WorkbenchId workbenchId, String artifactId,
            ManagedArtifactSourceKind sourceKind,
            String sourceStageInstanceIdentifier, String sourceRunId,
            String contractId, String title, String summary,
            String canonicalJson, String markdownProjection,
            String markdownTemplateVersion, String contentHash,
            WorkbenchContextCandidateStatus status, long version,
            Instant createdAt) {
        return new WorkbenchContextCandidate(
                candidateId, workbenchId, artifactId, sourceKind,
                sourceStageInstanceIdentifier, sourceRunId, contractId,
                title, summary, canonicalJson, markdownProjection,
                markdownTemplateVersion, contentHash, status, version, createdAt);
    }

    public WorkbenchContextRevision publish(
            long nextRevision, OwnerReference confirmedBy, Instant confirmedAt) {
        if (status != WorkbenchContextCandidateStatus.DRAFT) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.REQUEST_INVALID,
                    "only DRAFT candidates can be published");
        }
        if (nextRevision < 1L) {
            throw new IllegalArgumentException("revision must be positive");
        }
        WorkbenchContextRevision revision = WorkbenchContextRevision.create(
                workbenchId, artifactId, nextRevision, candidateId, contractId,
                title, summary, canonicalJson, markdownProjection,
                markdownTemplateVersion, contentHash, confirmedBy, confirmedAt);
        status = WorkbenchContextCandidateStatus.PUBLISHED;
        version++;
        return revision;
    }

    public void requireExactVersion(long expectedVersion) {
        if (version != expectedVersion) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.VERSION_CONFLICT,
                    "candidate version conflict");
        }
    }

    public void requireOwnedBy(WorkbenchId expectedWorkbenchId) {
        if (!workbenchId.equals(expectedWorkbenchId)) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.WORKBENCH_DELIVERY_NOT_FOUND,
                    "delivery candidate not found");
        }
    }
}
