package com.example.agentweb.domain.workbench.context;

import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.shared.DomainText;
import lombok.EqualsAndHashCode;
import lombok.Getter;

/**
 * 单次 Stage Run 冻结的全局上下文文档元数据。
 *
 * @author alex
 * @since 2026-08-05
 */
@Getter
@EqualsAndHashCode
public final class WorkbenchContextDocumentSnapshot {

    private final String contextDocumentIdentifier;
    private final String sourceStageInstanceIdentifier;
    private final String sourceRunIdentifier;
    private final String documentName;
    private final String briefDescription;
    private final WorkbenchContextReference reference;
    private final String publishedContentHash;
    private final WorkbenchContextDocumentContentState contentState;

    public WorkbenchContextDocumentSnapshot(
            String contextDocumentIdentifier,
            String sourceStageInstanceIdentifier,
            String sourceRunIdentifier,
            String documentName, String briefDescription,
            WorkbenchContextReference reference,
            String publishedContentHash,
            WorkbenchContextDocumentContentState contentState) {
        this.contextDocumentIdentifier = DomainText.require(
                contextDocumentIdentifier,
                "Context Document identifier", 128);
        this.sourceStageInstanceIdentifier = DomainText.require(
                sourceStageInstanceIdentifier,
                "Context Document source Stage identifier", 128);
        this.sourceRunIdentifier = optional(
                sourceRunIdentifier, "Context Document source Run identifier", 128);
        this.documentName = DomainText.require(
                documentName, "Context Document name", 256);
        this.briefDescription = DomainText.require(
                briefDescription, "Context Document description", 2000);
        if (reference == null || contentState == null) {
            throw new IllegalArgumentException(
                    "Context Document reference and content state are required");
        }
        if (reference.getKind() == WorkbenchContextReferenceKind.MANAGED_ARTIFACT
                && contentState != WorkbenchContextDocumentContentState.CURRENT) {
            throw new IllegalArgumentException(
                    "managed Context Document contentState must be CURRENT");
        }
        this.reference = reference;
        this.publishedContentHash = DomainText.requireSha256(
                publishedContentHash, "Context Document published content Hash");
        this.contentState = contentState;
    }

    public boolean referencesArtifact(String artifactId) {
        return reference.referencesArtifact(artifactId);
    }

    void appendCanonical(StringBuilder canonical) {
        CanonicalHashing.appendFramed(
                canonical, "contextDocumentIdentifier",
                contextDocumentIdentifier);
        CanonicalHashing.appendFramed(
                canonical, "sourceStageInstanceIdentifier",
                sourceStageInstanceIdentifier);
        CanonicalHashing.appendFramed(
                canonical, "sourceRunIdentifier", sourceRunIdentifier);
        CanonicalHashing.appendFramed(canonical, "documentName", documentName);
        CanonicalHashing.appendFramed(
                canonical, "briefDescription", briefDescription);
        CanonicalHashing.appendFramed(
                canonical, "referenceKind", reference.getKind().name());
        if (reference instanceof RepositoryFileContextReference file) {
            CanonicalHashing.appendFramed(
                    canonical, "repositoryKey",
                    file.getDocumentReference().getRepositoryKey());
            CanonicalHashing.appendFramed(
                    canonical, "relativePath",
                    file.getDocumentReference().getRelativePath());
        } else if (reference instanceof ManagedArtifactContextReference managed) {
            CanonicalHashing.appendFramed(
                    canonical, "artifactId", managed.getArtifactId());
            CanonicalHashing.appendFramed(
                    canonical, "revision", managed.getRevision());
        }
        CanonicalHashing.appendFramed(
                canonical, "publishedContentHash", publishedContentHash);
        CanonicalHashing.appendFramed(
                canonical, "contentState", contentState.name());
    }

    private static String optional(
            String value, String name, int maximumLength) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return DomainText.require(value, name, maximumLength);
    }
}
