package com.example.agentweb.interfaces.workbench.dto;

import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import lombok.Getter;

/**
 * 托管交付候选响应。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class DeliveryCandidateResponse {

    private final String candidateId;
    private final String artifactId;
    private final String contractId;
    private final String title;
    private final String summary;
    private final String canonicalJson;
    private final String markdownProjection;
    private final String contentHash;
    private final String status;
    private final long version;
    private final String sourceRunId;
    private final String sourceStageInstanceIdentifier;

    private DeliveryCandidateResponse(WorkbenchContextCandidate candidate) {
        this.candidateId = candidate.getCandidateId();
        this.artifactId = candidate.getArtifactId();
        this.contractId = candidate.getContractId();
        this.title = candidate.getTitle();
        this.summary = candidate.getSummary();
        this.canonicalJson = candidate.getCanonicalJson();
        this.markdownProjection = candidate.getMarkdownProjection();
        this.contentHash = candidate.getContentHash();
        this.status = candidate.getStatus().name();
        this.version = candidate.getVersion();
        this.sourceRunId = candidate.getSourceRunId();
        this.sourceStageInstanceIdentifier =
                candidate.getSourceStageInstanceIdentifier();
    }

    public static DeliveryCandidateResponse from(
            WorkbenchContextCandidate candidate) {
        return new DeliveryCandidateResponse(candidate);
    }
}
