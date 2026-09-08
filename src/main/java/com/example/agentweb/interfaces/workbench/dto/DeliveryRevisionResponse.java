package com.example.agentweb.interfaces.workbench.dto;

import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRevision;
import lombok.Getter;

/**
 * 不可变成果版本响应。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class DeliveryRevisionResponse {

    private final String artifactId;
    private final long revision;
    private final String contractId;
    private final String title;
    private final String summary;
    private final String canonicalJson;
    private final String markdownProjection;
    private final String contentHash;
    private final String confirmedByOwnerId;
    private final String confirmedByOwnerName;
    private final long confirmedAtEpochMillis;

    private DeliveryRevisionResponse(WorkbenchContextRevision revision) {
        this.artifactId = revision.getArtifactId();
        this.revision = revision.getRevision();
        this.contractId = revision.getContractId();
        this.title = revision.getTitle();
        this.summary = revision.getSummary();
        this.canonicalJson = revision.getCanonicalJson();
        this.markdownProjection = revision.getMarkdownProjection();
        this.contentHash = revision.getContentHash();
        this.confirmedByOwnerId = revision.getConfirmedBy().getOwnerId();
        this.confirmedByOwnerName = revision.getConfirmedBy().getOwnerName();
        this.confirmedAtEpochMillis = revision.getConfirmedAt().toEpochMilli();
    }

    public static DeliveryRevisionResponse from(WorkbenchContextRevision revision) {
        return new DeliveryRevisionResponse(revision);
    }
}
