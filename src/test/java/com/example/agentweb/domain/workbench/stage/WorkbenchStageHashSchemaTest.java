package com.example.agentweb.domain.workbench.stage;

import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.workbench.RunMode;
import com.example.agentweb.infra.workbench.WorkbenchStageSnapshotJsonMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T21：Stage draft／revision／snapshot 的 @1／@2 Hash schema 合同。
 *
 * @author alex
 * @since 2026-09-08
 */
class WorkbenchStageHashSchemaTest {

    private static final Instant PUBLISHED_AT =
            Instant.parse("2026-09-08T08:00:00Z");
    private static final StageCatalogEditor EDITOR =
            StageCatalogEditor.create("admin-1", "Alex");

    @Test
    void should_KeepDraftAndRevisionV1Hash_UnchangedForLegacyFixture() {
        WorkbenchStageDraftContent draft = legacyDraft();
        assertEquals(WorkbenchStageDraftContent.HASH_SCHEMA_V1, draft.getHashSchema());
        assertNull(draft.getExecutionDefaults());
        assertNull(draft.getDeliveryContract());

        String expectedDraftHash = CanonicalHashing.sha256(legacyDraftCanonical());
        assertEquals(expectedDraftHash, draft.getDraftHash());

        WorkbenchStageDefinitionRevision revision = restoreLegacyRevision(draft);
        assertEquals(WorkbenchStageDefinitionRevision.HASH_SCHEMA_V1,
                revision.getHashSchema());
        assertEquals(CanonicalHashing.sha256(legacyRevisionCanonical()),
                revision.getDefinitionHash());
    }

    @Test
    void should_IncludeNewFieldsInV2Hashes_AndRejectUnknownOrV1WithNewFields() {
        WorkbenchStageDraftContent withContract = WorkbenchStageDraftContent.create(
                10, "需求分析", "阶段说明", "按事件风暴分析",
                Set.of(RunMode.DISCUSS_READ_ONLY), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(),
                StageExecutionDefaults.of(RunMode.DISCUSS_READ_ONLY, "p1", null, null),
                StageDeliveryContract.of(null, StageDeliveryContract.REQUIREMENTS_V1));
        WorkbenchStageDraftContent withoutFields = WorkbenchStageDraftContent.create(
                10, "需求分析", "阶段说明", "按事件风暴分析",
                Set.of(RunMode.DISCUSS_READ_ONLY), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(),
                null, null);

        assertEquals(WorkbenchStageDraftContent.HASH_SCHEMA_V2,
                withContract.getHashSchema());
        assertNotEquals(withContract.getDraftHash(), withoutFields.getDraftHash());
        assertThrows(StageCatalogException.class,
                () -> WorkbenchStageDraftContent.restore(
                        WorkbenchStageDraftContent.HASH_SCHEMA_V1,
                        10, "需求分析", "阶段说明", "按事件风暴分析",
                        Set.of(RunMode.DISCUSS_READ_ONLY), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        StageExecutionDefaults.of(
                                RunMode.DISCUSS_READ_ONLY, null, null, null),
                        null));
        assertThrows(StageCatalogException.class,
                () -> WorkbenchStageDraftContent.restore(
                        "workbench-stage-draft@9",
                        10, "需求分析", "阶段说明", "按事件风暴分析",
                        Set.of(RunMode.DISCUSS_READ_ONLY), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        null, null));

        WorkbenchStageDefinitionRevision published = publishV2(withContract);
        assertEquals(WorkbenchStageDefinitionRevision.HASH_SCHEMA_V2,
                published.getHashSchema());
        assertNotNull(published.getDeliveryContract());
        assertNotEquals(
                restoreLegacyRevision(legacyDraft()).getDefinitionHash(),
                published.getDefinitionHash());

        assertThrows(IllegalArgumentException.class,
                () -> WorkbenchStageDefinitionRevision.restore(
                        WorkbenchStageDefinitionRevision.HASH_SCHEMA_V1,
                        "requirement-analysis", 1L, withContract,
                        emptyCapabilities(), published.getDefinitionHash(),
                        EDITOR, PUBLISHED_AT));
        assertThrows(IllegalArgumentException.class,
                () -> WorkbenchStageDefinitionRevision.restore(
                        "workbench-stage-revision@9",
                        "requirement-analysis", 1L, withoutFields,
                        emptyCapabilities(), published.getDefinitionHash(),
                        EDITOR, PUBLISHED_AT));
    }

    @Test
    void should_CreateV2SnapshotFromV1Definition_AndRejectTamperedSchema() {
        WorkbenchStageDefinitionRevision legacy = restoreLegacyRevision(legacyDraft());
        WorkbenchStageSnapshot snapshot =
                WorkbenchStageSnapshot.fromPublishedRevision(legacy);

        assertEquals(WorkbenchStageSnapshot.HASH_SCHEMA_V2, snapshot.getHashSchema());
        assertEquals(WorkbenchStageDefinitionRevision.HASH_SCHEMA_V1,
                snapshot.getDefinitionSchema());
        assertEquals(legacy.getDefinitionHash(), snapshot.getDefinitionHash());
        assertNull(snapshot.getExecutionDefaults());
        assertNull(snapshot.getDeliveryContract());

        String v1SnapshotHash = computeV1SnapshotHash(legacy);
        WorkbenchStageSnapshot restoredV1 = WorkbenchStageSnapshot.restore(
                WorkbenchStageSnapshot.HASH_SCHEMA_V1,
                legacy.getDefinitionIdentifier(), legacy.getRevisionNumber(),
                null, legacy.getDefinitionHash(), legacy.getSequenceNumber(),
                legacy.getDisplayName(), legacy.getDescription(),
                legacy.getStageRules(), legacy.getAllowedRunModes(),
                legacy.getCommandReferences(), legacy.getSkillReferences(),
                legacy.getMcpServerReferences(), null, null, v1SnapshotHash);
        assertEquals(WorkbenchStageSnapshot.HASH_SCHEMA_V1, restoredV1.getHashSchema());
        assertEquals(v1SnapshotHash, restoredV1.getSnapshotHash());
        assertNotEquals(restoredV1.getSnapshotHash(), snapshot.getSnapshotHash());

        WorkbenchStageDefinitionRevision published = publishV2(
                WorkbenchStageDraftContent.create(
                        10, "需求分析", "阶段说明", "按事件风暴分析",
                        Set.of(RunMode.DISCUSS_READ_ONLY), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        null,
                        StageDeliveryContract.of(
                                null, StageDeliveryContract.REQUIREMENTS_V1)));
        WorkbenchStageSnapshot withContract =
                WorkbenchStageSnapshot.fromPublishedRevision(published);
        assertNotNull(withContract.getDeliveryContract());
        assertNotEquals(snapshot.getSnapshotHash(), withContract.getSnapshotHash());
        assertEquals(StageDeliveryContract.REQUIREMENTS_V1,
                withContract.getDeliveryContract().getOutputKind());

        WorkbenchStageSnapshotJsonMapper mapper =
                new WorkbenchStageSnapshotJsonMapper(new ObjectMapper());
        String json = mapper.write(withContract);
        assertTrue(json.contains(WorkbenchStageSnapshot.HASH_SCHEMA_V2));
        WorkbenchStageSnapshot roundTrip =
                mapper.read(json, withContract.getSnapshotHash());
        assertEquals(withContract.getSnapshotHash(), roundTrip.getSnapshotHash());
        assertEquals(withContract.getDeliveryContract(),
                roundTrip.getDeliveryContract());

        String v1Json = mapper.write(restoredV1);
        assertTrue(v1Json.contains(WorkbenchStageSnapshot.HASH_SCHEMA_V1));
        assertEquals(restoredV1.getSnapshotHash(),
                mapper.read(v1Json, restoredV1.getSnapshotHash()).getSnapshotHash());

        assertThrows(IllegalStateException.class,
                () -> mapper.read(json.replace(
                        WorkbenchStageSnapshot.HASH_SCHEMA_V2,
                        "workbench-stage-snapshot@9"),
                        withContract.getSnapshotHash()));
        assertThrows(IllegalArgumentException.class,
                () -> WorkbenchStageSnapshot.restore(
                        WorkbenchStageSnapshot.HASH_SCHEMA_V1,
                        legacy.getDefinitionIdentifier(), legacy.getRevisionNumber(),
                        null, legacy.getDefinitionHash(), legacy.getSequenceNumber(),
                        legacy.getDisplayName(), legacy.getDescription(),
                        legacy.getStageRules(), legacy.getAllowedRunModes(),
                        legacy.getCommandReferences(), legacy.getSkillReferences(),
                        legacy.getMcpServerReferences(),
                        null,
                        StageDeliveryContract.of(
                                null, StageDeliveryContract.REQUIREMENTS_V1),
                        v1SnapshotHash));
    }

    @Test
    void should_RejectExecutionDefaultOutsideAllowedRunModes() {
        assertThrows(StageCatalogException.class,
                () -> WorkbenchStageDraftContent.create(
                        10, "需求分析", "阶段说明", "按事件风暴分析",
                        Set.of(RunMode.DISCUSS_READ_ONLY), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        StageExecutionDefaults.of(
                                RunMode.MODIFY_WORKSPACE, null, null, null),
                        null));
    }

    private static WorkbenchStageDraftContent legacyDraft() {
        return WorkbenchStageDraftContent.create(
                10, "需求分析", "阶段说明", "按事件风暴分析",
                Set.of(RunMode.DISCUSS_READ_ONLY), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList());
    }

    private static WorkbenchStageDefinitionRevision restoreLegacyRevision(
            WorkbenchStageDraftContent draft) {
        String hash = CanonicalHashing.sha256(legacyRevisionCanonical());
        return WorkbenchStageDefinitionRevision.restore(
                WorkbenchStageDefinitionRevision.HASH_SCHEMA_V1,
                "requirement-analysis", 1L, draft, emptyCapabilities(), hash,
                EDITOR, PUBLISHED_AT);
    }

    private static WorkbenchStageDefinitionRevision publishV2(
            WorkbenchStageDraftContent draft) {
        WorkbenchStageCatalog catalog = WorkbenchStageCatalog.empty();
        catalog.createDraft("requirement-analysis", draft, EDITOR, PUBLISHED_AT);
        return catalog.publishDraft(
                "requirement-analysis", catalog.getCatalogVersion(), 1L,
                emptyCapabilities(), EDITOR, PUBLISHED_AT.plusSeconds(1));
    }

    private static ResolvedStageCapabilities emptyCapabilities() {
        return new ResolvedStageCapabilities(List.of(), List.of(), List.of());
    }

    private static String legacyDraftCanonical() {
        StringBuilder canonical = new StringBuilder();
        CanonicalHashing.appendFramed(
                canonical, "schema", WorkbenchStageDraftContent.HASH_SCHEMA_V1);
        CanonicalHashing.appendFramed(canonical, "sequenceNumber", 10);
        CanonicalHashing.appendFramed(canonical, "displayName", "需求分析");
        CanonicalHashing.appendFramed(canonical, "description", "阶段说明");
        CanonicalHashing.appendFramed(canonical, "stageRules", "按事件风暴分析");
        CanonicalHashing.appendFramed(
                canonical, "runMode", RunMode.DISCUSS_READ_ONLY.name());
        return canonical.toString();
    }

    private static String legacyRevisionCanonical() {
        StringBuilder canonical = new StringBuilder();
        CanonicalHashing.appendFramed(
                canonical, "schema",
                WorkbenchStageDefinitionRevision.HASH_SCHEMA_V1);
        CanonicalHashing.appendFramed(
                canonical, "definitionIdentifier", "requirement-analysis");
        CanonicalHashing.appendFramed(canonical, "revisionNumber", 1L);
        CanonicalHashing.appendFramed(canonical, "sequenceNumber", 10);
        CanonicalHashing.appendFramed(canonical, "displayName", "需求分析");
        CanonicalHashing.appendFramed(canonical, "description", "阶段说明");
        CanonicalHashing.appendFramed(canonical, "stageRules", "按事件风暴分析");
        CanonicalHashing.appendFramed(
                canonical, "runMode", RunMode.DISCUSS_READ_ONLY.name());
        return canonical.toString();
    }

    private static String computeV1SnapshotHash(
            WorkbenchStageDefinitionRevision revision) {
        StringBuilder canonical = new StringBuilder();
        CanonicalHashing.appendFramed(
                canonical, "schema", WorkbenchStageSnapshot.HASH_SCHEMA_V1);
        CanonicalHashing.appendFramed(
                canonical, "definitionIdentifier", revision.getDefinitionIdentifier());
        CanonicalHashing.appendFramed(
                canonical, "definitionRevision", revision.getRevisionNumber());
        CanonicalHashing.appendFramed(
                canonical, "definitionHash", revision.getDefinitionHash());
        CanonicalHashing.appendFramed(
                canonical, "sequenceNumber", revision.getSequenceNumber());
        CanonicalHashing.appendFramed(
                canonical, "displayName", revision.getDisplayName());
        CanonicalHashing.appendFramed(
                canonical, "description", revision.getDescription());
        CanonicalHashing.appendFramed(
                canonical, "stageRules", revision.getStageRules());
        for (RunMode mode : revision.getAllowedRunModes()) {
            CanonicalHashing.appendFramed(canonical, "runMode", mode.name());
        }
        return CanonicalHashing.sha256(canonical.toString());
    }
}
