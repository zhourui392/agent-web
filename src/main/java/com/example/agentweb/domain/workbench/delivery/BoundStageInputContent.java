package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.shared.DomainText;
import lombok.Getter;

/**
 * 注入 Prompt 的固定阶段输入正文。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class BoundStageInputContent {

    private final String artifactId;
    private final long revision;
    private final String contentHash;
    private final String contractId;
    private final String title;
    private final String canonicalJson;
    private final String markdownProjection;

    private BoundStageInputContent(
            String artifactId, long revision, String contentHash,
            String contractId, String title, String canonicalJson,
            String markdownProjection) {
        this.artifactId = DomainText.require(artifactId, "artifact id", 128);
        if (revision < 1L) {
            throw new IllegalArgumentException("revision must be positive");
        }
        this.revision = revision;
        this.contentHash = DomainText.requireSha256(contentHash, "content hash");
        this.contractId = DomainText.require(contractId, "contract id", 64);
        this.title = DomainText.require(title, "title", 256);
        this.canonicalJson = DomainText.require(
                canonicalJson, "canonical json", 64 * 1024);
        this.markdownProjection = DomainText.require(
                markdownProjection, "markdown projection", 64 * 1024);
    }

    public static BoundStageInputContent of(
            String artifactId, long revision, String contentHash,
            String contractId, String title, String canonicalJson,
            String markdownProjection) {
        return new BoundStageInputContent(
                artifactId, revision, contentHash, contractId, title,
                canonicalJson, markdownProjection);
    }

    public String promptText() {
        return "Bound stage input artifactId=" + artifactId
                + " revision=" + revision
                + " contentHash=" + contentHash
                + " contractId=" + contractId
                + " title=" + title
                + "\nCanonical JSON:\n" + canonicalJson
                + "\nMarkdown projection:\n" + markdownProjection;
    }
}
