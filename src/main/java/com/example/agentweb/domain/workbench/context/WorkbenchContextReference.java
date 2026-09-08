package com.example.agentweb.domain.workbench.context;

/**
 * 全局上下文文档的封闭引用；仅允许仓库文件与托管成果两种实现。
 *
 * @author alex
 * @since 2026-09-08
 */
public sealed interface WorkbenchContextReference
        permits RepositoryFileContextReference,
        ManagedArtifactContextReference {

    WorkbenchContextReferenceKind getKind();

    boolean referencesArtifact(String artifactId);

    String promptIdentity();
}
