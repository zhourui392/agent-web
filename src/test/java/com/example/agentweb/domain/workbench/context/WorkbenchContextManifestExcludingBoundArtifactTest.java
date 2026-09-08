package com.example.agentweb.domain.workbench.context;

import com.example.agentweb.domain.workbench.WorkbenchId;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T19：固定 StageRunInput 投影剔除同 artifact，保留其他共享文档。
 *
 * @author alex
 * @since 2026-09-08
 */
class WorkbenchContextManifestExcludingBoundArtifactTest {

    private static final String HASH =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void should_StripSameArtifact_KeepOtherDocuments() {
        WorkbenchContextDocumentSnapshot boundV2 =
                new WorkbenchContextDocumentSnapshot(
                        "req-v2", "stage-requirements", "run-req-2",
                        "需求 v2", "目录中的更新版本",
                        ManagedArtifactContextReference.of(
                                "requirements-artifact-1", 2L),
                        HASH, WorkbenchContextDocumentContentState.CURRENT);
        WorkbenchContextDocumentSnapshot otherFile =
                new WorkbenchContextDocumentSnapshot(
                        "shared-file", "stage-analysis", null,
                        "共享资料", "另一份文件资料",
                        RepositoryFileContextReference.of(
                                "agent-web", "docs/shared.md"),
                        HASH, WorkbenchContextDocumentContentState.CURRENT);
        WorkbenchContextDocumentSnapshot otherManaged =
                new WorkbenchContextDocumentSnapshot(
                        "other-artifact", "stage-analysis", "run-other",
                        "其他成果", "不同 artifact",
                        ManagedArtifactContextReference.of(
                                "other-artifact-9", 1L),
                        HASH, WorkbenchContextDocumentContentState.CURRENT);

        List<WorkbenchContextDocumentSnapshot> catalog =
                Arrays.asList(boundV2, otherFile, otherManaged);
        WorkbenchContextManifest full = WorkbenchContextManifest.freeze(
                WorkbenchId.of("workbench-1"), 7L,
                WorkbenchContextManifest.hashV2(7L, catalog),
                catalog,
                WorkbenchContextManifest.promptFor(7L, catalog));

        WorkbenchContextManifest projected =
                full.excludingBoundArtifact("requirements-artifact-1");

        assertEquals(2, projected.getDocuments().size());
        assertEquals("shared-file",
                projected.getDocuments().get(0).getContextDocumentIdentifier());
        assertEquals("other-artifact",
                projected.getDocuments().get(1).getContextDocumentIdentifier());
        assertInstanceOf(RepositoryFileContextReference.class,
                projected.getDocuments().get(0).getReference());
        ManagedArtifactContextReference keptManaged = assertInstanceOf(
                ManagedArtifactContextReference.class,
                projected.getDocuments().get(1).getReference());
        assertEquals("other-artifact-9", keptManaged.getArtifactId());
        assertNotEquals(full.getContextHash(), projected.getContextHash());
        assertEquals(
                WorkbenchContextManifest.hashV2(7L, projected.getDocuments()),
                projected.getContextHash());
        assertTrue(projected.getPromptContent().contains("共享资料"));
        assertTrue(projected.getPromptContent().contains("其他成果"));
        assertTrue(!projected.getPromptContent().contains("需求 v2"));
        assertEquals(7L, projected.getContextVersion());
    }

    @Test
    void should_KeepCatalogUnchanged_When_ArtifactAbsent() {
        WorkbenchContextDocumentSnapshot file =
                new WorkbenchContextDocumentSnapshot(
                        "shared-file", "stage-analysis", null,
                        "共享资料", "文件",
                        RepositoryFileContextReference.of(
                                "agent-web", "docs/shared.md"),
                        HASH, WorkbenchContextDocumentContentState.CURRENT);
        WorkbenchContextManifest manifest = WorkbenchContextManifest.freeze(
                WorkbenchId.of("workbench-1"), 3L,
                WorkbenchContextManifest.hashV2(
                        3L, Arrays.asList(file)),
                Arrays.asList(file),
                WorkbenchContextManifest.promptFor(3L, Arrays.asList(file)));

        WorkbenchContextManifest same =
                manifest.excludingBoundArtifact("missing-artifact");
        assertSame(manifest, same);
        assertEquals(1, same.getDocuments().size());
    }
}
