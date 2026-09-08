package com.example.agentweb.infra.workbench;

import com.example.agentweb.domain.workbench.context.ManagedArtifactContextReference;
import com.example.agentweb.domain.workbench.context.RepositoryFileContextReference;
import com.example.agentweb.domain.workbench.context.WorkbenchContextDocumentContentState;
import com.example.agentweb.domain.workbench.context.WorkbenchContextDocumentSnapshot;
import com.example.agentweb.domain.workbench.context.WorkbenchContextReferenceKind;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T20：context_documents_json 旧裸数组与 @2 编解码合同。
 *
 * @author alex
 * @since 2026-09-08
 */
class WorkbenchJsonCodecContextDocumentTest {

    private static final String HASH =
            "0000000000000000000000000000000000000000000000000000000000000000";

    private final WorkbenchJsonCodec codec = new WorkbenchJsonCodec();

    @Test
    void should_ReadEmptyLegacyArray() {
        List<WorkbenchContextDocumentSnapshot> documents =
                codec.readContextDocumentSnapshots("[]");
        assertTrue(documents.isEmpty());
    }

    @Test
    void should_ReadLegacyRepositoryFileElement() {
        String json = "["
                + "{"
                + "\"contextDocumentIdentifier\":\"doc-1\","
                + "\"sourceStageInstanceIdentifier\":\"analysis-stage\","
                + "\"sourceRunIdentifier\":null,"
                + "\"documentName\":\"需求说明\","
                + "\"briefDescription\":\"已发布文件\","
                + "\"repositoryKey\":\"primary\","
                + "\"relativePath\":\"docs/requirements.md\","
                + "\"publishedContentHash\":\"" + HASH + "\","
                + "\"contentState\":\"CURRENT\""
                + "}"
                + "]";
        List<WorkbenchContextDocumentSnapshot> documents =
                codec.readContextDocumentSnapshots(json);
        assertEquals(1, documents.size());
        WorkbenchContextDocumentSnapshot document = documents.get(0);
        assertEquals("doc-1", document.getContextDocumentIdentifier());
        assertEquals(WorkbenchContextReferenceKind.REPOSITORY_FILE,
                document.getReference().getKind());
        RepositoryFileContextReference file =
                assertInstanceOf(RepositoryFileContextReference.class,
                        document.getReference());
        assertEquals("primary", file.getDocumentReference().getRepositoryKey());
        assertEquals("docs/requirements.md",
                file.getDocumentReference().getRelativePath());
        assertEquals(WorkbenchContextDocumentContentState.CURRENT,
                document.getContentState());
    }

    @Test
    void should_RoundTripV2FileAndManagedAndMixedLegacy() {
        WorkbenchContextDocumentSnapshot file =
                new WorkbenchContextDocumentSnapshot(
                        "doc-1", "analysis-stage", null,
                        "需求说明", "已发布文件",
                        RepositoryFileContextReference.of(
                                "primary", "docs/requirements.md"),
                        HASH, WorkbenchContextDocumentContentState.CURRENT);
        WorkbenchContextDocumentSnapshot managed =
                new WorkbenchContextDocumentSnapshot(
                        "doc-2", "analysis-stage", "source-run-1",
                        "需求基线", "用户确认的需求版本",
                        ManagedArtifactContextReference.of(
                                "requirements-artifact-1", 1L),
                        HASH, WorkbenchContextDocumentContentState.CURRENT);

        String written = codec.writeContextDocumentSnapshots(
                Arrays.asList(file, managed));
        assertTrue(written.contains("\"schema\":\"workbench-context-document@2\""));
        assertTrue(written.contains("\"kind\":\"REPOSITORY_FILE\""));
        assertTrue(written.contains("\"kind\":\"MANAGED_ARTIFACT\""));
        assertTrue(!written.contains("\"repositoryKey\":\"primary\"")
                || written.contains("\"documentReference\""));

        List<WorkbenchContextDocumentSnapshot> restored =
                codec.readContextDocumentSnapshots(written);
        assertEquals(2, restored.size());
        assertEquals(file, restored.get(0));
        assertEquals(managed, restored.get(1));

        String legacyElement = "{"
                + "\"contextDocumentIdentifier\":\"legacy-1\","
                + "\"sourceStageInstanceIdentifier\":\"analysis-stage\","
                + "\"sourceRunIdentifier\":null,"
                + "\"documentName\":\"旧文件\","
                + "\"briefDescription\":\"旧形态\","
                + "\"repositoryKey\":\"primary\","
                + "\"relativePath\":\"docs/legacy.md\","
                + "\"publishedContentHash\":\"" + HASH + "\","
                + "\"contentState\":\"CONTENT_CHANGED\""
                + "}";
        String v2Only = codec.writeContextDocumentSnapshots(
                Arrays.asList(file, managed));
        String mixed = "[" + legacyElement + ","
                + v2Only.substring(1, v2Only.length() - 1) + "]";
        List<WorkbenchContextDocumentSnapshot> mixedDocs =
                codec.readContextDocumentSnapshots(mixed);
        assertEquals(3, mixedDocs.size());
        assertEquals(WorkbenchContextReferenceKind.REPOSITORY_FILE,
                mixedDocs.get(0).getReference().getKind());
        assertEquals(WorkbenchContextDocumentContentState.CONTENT_CHANGED,
                mixedDocs.get(0).getContentState());
        assertEquals(file, mixedDocs.get(1));
        assertEquals(managed, mixedDocs.get(2));
    }

    @Test
    void should_RejectIllegalShapes() {
        assertThrows(IllegalStateException.class,
                () -> codec.readContextDocumentSnapshots("null"));
        assertThrows(IllegalStateException.class,
                () -> codec.readContextDocumentSnapshots("{}"));
        assertThrows(IllegalStateException.class,
                () -> codec.readContextDocumentSnapshots("[null]"));
        assertThrows(IllegalStateException.class,
                () -> codec.readContextDocumentSnapshots("[{"
                        + "\"schema\":\"workbench-context-document@9\","
                        + "\"contextDocumentIdentifier\":\"doc-1\","
                        + "\"sourceStageInstanceIdentifier\":\"s\","
                        + "\"documentName\":\"n\","
                        + "\"briefDescription\":\"d\","
                        + "\"reference\":{\"kind\":\"REPOSITORY_FILE\","
                        + "\"documentReference\":{\"repositoryKey\":\"primary\","
                        + "\"relativePath\":\"a.md\"}},"
                        + "\"publishedContentHash\":\"" + HASH + "\","
                        + "\"contentState\":\"CURRENT\"}]"));
        assertThrows(IllegalStateException.class,
                () -> codec.readContextDocumentSnapshots("[{"
                        + "\"contextDocumentIdentifier\":\"doc-1\","
                        + "\"sourceStageInstanceIdentifier\":\"s\","
                        + "\"documentName\":\"n\","
                        + "\"briefDescription\":\"d\","
                        + "\"reference\":{\"kind\":\"REPOSITORY_FILE\","
                        + "\"documentReference\":{\"repositoryKey\":\"primary\","
                        + "\"relativePath\":\"a.md\"}},"
                        + "\"publishedContentHash\":\"" + HASH + "\","
                        + "\"contentState\":\"CURRENT\"}]"));
        assertThrows(IllegalStateException.class,
                () -> codec.readContextDocumentSnapshots("[{"
                        + "\"schema\":\"workbench-context-document@2\","
                        + "\"contextDocumentIdentifier\":\"doc-1\","
                        + "\"sourceStageInstanceIdentifier\":\"s\","
                        + "\"documentName\":\"n\","
                        + "\"briefDescription\":\"d\","
                        + "\"repositoryKey\":\"primary\","
                        + "\"relativePath\":\"a.md\","
                        + "\"reference\":{\"kind\":\"REPOSITORY_FILE\","
                        + "\"documentReference\":{\"repositoryKey\":\"primary\","
                        + "\"relativePath\":\"a.md\"}},"
                        + "\"publishedContentHash\":\"" + HASH + "\","
                        + "\"contentState\":\"CURRENT\"}]"));
        assertThrows(IllegalStateException.class,
                () -> codec.readContextDocumentSnapshots("[{"
                        + "\"schema\":\"workbench-context-document@2\","
                        + "\"contextDocumentIdentifier\":\"doc-1\","
                        + "\"sourceStageInstanceIdentifier\":\"s\","
                        + "\"documentName\":\"n\","
                        + "\"briefDescription\":\"d\","
                        + "\"reference\":{\"kind\":\"UNKNOWN_KIND\","
                        + "\"artifactId\":\"a\",\"revision\":1},"
                        + "\"publishedContentHash\":\"" + HASH + "\","
                        + "\"contentState\":\"CURRENT\"}]"));
        assertThrows(IllegalStateException.class,
                () -> codec.readContextDocumentSnapshots("[{"
                        + "\"schema\":\"workbench-context-document@2\","
                        + "\"contextDocumentIdentifier\":\"doc-1\","
                        + "\"sourceStageInstanceIdentifier\":\"s\","
                        + "\"documentName\":\"n\","
                        + "\"briefDescription\":\"d\","
                        + "\"reference\":{\"kind\":\"MANAGED_ARTIFACT\","
                        + "\"artifactId\":\"a\",\"revision\":1,"
                        + "\"documentReference\":{\"repositoryKey\":\"primary\","
                        + "\"relativePath\":\"a.md\"}},"
                        + "\"publishedContentHash\":\"" + HASH + "\","
                        + "\"contentState\":\"CURRENT\"}]"));
        assertThrows(IllegalArgumentException.class,
                () -> codec.readContextDocumentSnapshots("[{"
                        + "\"schema\":\"workbench-context-document@2\","
                        + "\"contextDocumentIdentifier\":\"doc-1\","
                        + "\"sourceStageInstanceIdentifier\":\"s\","
                        + "\"documentName\":\"n\","
                        + "\"briefDescription\":\"d\","
                        + "\"reference\":{\"kind\":\"MANAGED_ARTIFACT\","
                        + "\"artifactId\":\"a\",\"revision\":1},"
                        + "\"publishedContentHash\":\"" + HASH + "\","
                        + "\"contentState\":\"CONTENT_CHANGED\"}]"));
        assertThrows(IllegalArgumentException.class,
                () -> codec.readContextDocumentSnapshots("[{"
                        + "\"schema\":\"workbench-context-document@2\","
                        + "\"contextDocumentIdentifier\":\"doc-1\","
                        + "\"sourceStageInstanceIdentifier\":\"s\","
                        + "\"documentName\":\"n\","
                        + "\"briefDescription\":\"d\","
                        + "\"reference\":{\"kind\":\"REPOSITORY_FILE\","
                        + "\"documentReference\":{\"repositoryKey\":\"primary\","
                        + "\"relativePath\":\"../escape.md\"}},"
                        + "\"publishedContentHash\":\"" + HASH + "\","
                        + "\"contentState\":\"CURRENT\"}]"));
        assertEquals(Collections.emptyList(),
                codec.readContextDocumentSnapshots("[]"));
    }
}
