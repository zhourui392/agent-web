package com.example.agentweb.domain.workbench.context;

import com.example.agentweb.domain.workbench.DocumentReference;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.Objects;

/**
 * 指向仓库文件的全局上下文引用。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
@EqualsAndHashCode
public final class RepositoryFileContextReference
        implements WorkbenchContextReference {

    private final DocumentReference documentReference;

    private RepositoryFileContextReference(DocumentReference documentReference) {
        this.documentReference = Objects.requireNonNull(
                documentReference, "document reference");
    }

    public static RepositoryFileContextReference of(
            DocumentReference documentReference) {
        return new RepositoryFileContextReference(documentReference);
    }

    public static RepositoryFileContextReference of(
            String repositoryKey, String relativePath) {
        return of(DocumentReference.of(repositoryKey, relativePath));
    }

    @Override
    public WorkbenchContextReferenceKind getKind() {
        return WorkbenchContextReferenceKind.REPOSITORY_FILE;
    }

    @Override
    public boolean referencesArtifact(String artifactId) {
        return false;
    }

    @Override
    public String promptIdentity() {
        return documentReference.toString();
    }
}
