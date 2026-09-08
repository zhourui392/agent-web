package com.example.agentweb.domain.workbench.context;

import com.example.agentweb.domain.shared.DomainText;
import lombok.EqualsAndHashCode;
import lombok.Getter;

/**
 * 指向托管成果精确版本的全局上下文引用。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
@EqualsAndHashCode
public final class ManagedArtifactContextReference
        implements WorkbenchContextReference {

    private final String artifactId;
    private final long revision;

    private ManagedArtifactContextReference(String artifactId, long revision) {
        this.artifactId = DomainText.require(artifactId, "artifact id", 128);
        if (revision < 1L) {
            throw new IllegalArgumentException("revision must be positive");
        }
        this.revision = revision;
    }

    public static ManagedArtifactContextReference of(
            String artifactId, long revision) {
        return new ManagedArtifactContextReference(artifactId, revision);
    }

    @Override
    public WorkbenchContextReferenceKind getKind() {
        return WorkbenchContextReferenceKind.MANAGED_ARTIFACT;
    }

    @Override
    public boolean referencesArtifact(String artifactId) {
        if (artifactId == null || artifactId.trim().isEmpty()) {
            return false;
        }
        return this.artifactId.equals(artifactId.trim());
    }

    @Override
    public String promptIdentity() {
        return artifactId + "@" + revision;
    }
}
