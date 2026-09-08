package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.shared.DomainText;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.WorkbenchId;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * 已确认的不可变托管成果版本。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class WorkbenchContextRevision {

    private final WorkbenchId workbenchId;
    private final String artifactId;
    private final long revision;
    private final ManagedArtifactSourceKind sourceKind;
    private final String candidateId;
    private final String contractId;
    private final String title;
    private final String summary;
    private final String canonicalJson;
    private final String markdownProjection;
    private final String markdownTemplateVersion;
    private final String contentHash;
    private final OwnerReference confirmedBy;
    private final Instant confirmedAt;

    private WorkbenchContextRevision(
            WorkbenchId workbenchId, String artifactId, long revision,
            ManagedArtifactSourceKind sourceKind, String candidateId,
            String contractId, String title, String summary,
            String canonicalJson, String markdownProjection,
            String markdownTemplateVersion, String contentHash,
            OwnerReference confirmedBy, Instant confirmedAt) {
        this.workbenchId = Objects.requireNonNull(workbenchId, "workbench id");
        this.artifactId = DomainText.require(artifactId, "artifact id", 128);
        if (revision < 1L) {
            throw new IllegalArgumentException("revision must be positive");
        }
        this.revision = revision;
        this.sourceKind = Objects.requireNonNull(sourceKind, "source kind");
        this.candidateId = DomainText.require(candidateId, "candidate id", 128);
        this.contractId = DomainText.require(contractId, "contract id", 64);
        this.title = DomainText.require(title, "revision title", 256);
        this.summary = summary == null ? "" : DomainText.require(summary, "summary", 2048);
        this.canonicalJson = DomainText.require(
                canonicalJson, "canonical json", 64 * 1024);
        this.markdownProjection = DomainText.require(
                markdownProjection, "markdown projection", 64 * 1024);
        this.markdownTemplateVersion = DomainText.require(
                markdownTemplateVersion, "markdown template version", 64);
        this.contentHash = DomainText.requireSha256(contentHash, "content hash");
        this.confirmedBy = Objects.requireNonNull(confirmedBy, "confirmed by");
        this.confirmedAt = DomainText.requireTime(confirmedAt, "confirmed at");
    }

    static WorkbenchContextRevision create(
            WorkbenchId workbenchId, String artifactId, long revision,
            String candidateId, String contractId, String title, String summary,
            String canonicalJson, String markdownProjection,
            String markdownTemplateVersion, String contentHash,
            OwnerReference confirmedBy, Instant confirmedAt) {
        return new WorkbenchContextRevision(
                workbenchId, artifactId, revision,
                ManagedArtifactSourceKind.MANAGED_ARTIFACT, candidateId,
                contractId, title, summary, canonicalJson, markdownProjection,
                markdownTemplateVersion, contentHash, confirmedBy, confirmedAt);
    }

    public static WorkbenchContextRevision restore(
            WorkbenchId workbenchId, String artifactId, long revision,
            ManagedArtifactSourceKind sourceKind, String candidateId,
            String contractId, String title, String summary,
            String canonicalJson, String markdownProjection,
            String markdownTemplateVersion, String contentHash,
            OwnerReference confirmedBy, Instant confirmedAt) {
        return new WorkbenchContextRevision(
                workbenchId, artifactId, revision, sourceKind, candidateId,
                contractId, title, summary, canonicalJson, markdownProjection,
                markdownTemplateVersion, contentHash, confirmedBy, confirmedAt);
    }
}
