package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 托管目录发布与候选状态测试。
 *
 * @author alex
 * @since 2026-09-08
 */
class WorkbenchContextPublishTest {

    private static final Instant NOW = Instant.parse("2026-09-08T10:00:00Z");
    private static final OwnerReference OWNER =
            OwnerReference.of("owner-1", "Alex");
    private static final WorkbenchId WORKBENCH_ID =
            WorkbenchId.of("wb-1");

    @Test
    void should_PublishManagedRevisionAndAdvanceContextVersion() {
        WorkbenchContext context = WorkbenchContext.createEmpty(WORKBENCH_ID);
        WorkbenchContextCandidate candidate = draftCandidate();

        WorkbenchContextRevision revision = context.publishManagedRevision(
                candidate, 1L, OWNER, NOW, 0L);

        assertEquals(1L, context.getVersion());
        assertEquals(1L, revision.getRevision());
        assertEquals(WorkbenchContextCandidateStatus.PUBLISHED,
                candidate.getStatus());
        assertEquals(candidate.getContentHash(), revision.getContentHash());
    }

    @Test
    void should_KeepV1RevisionImmutable_When_LaterRevisionPublished_T24() {
        WorkbenchContext context = WorkbenchContext.createEmpty(WORKBENCH_ID);
        WorkbenchContextCandidate first = draftCandidate();
        WorkbenchContextRevision v1 = context.publishManagedRevision(
                first, 1L, OWNER, NOW, 0L);
        String v1Hash = v1.getContentHash();
        String v1Json = v1.getCanonicalJson();

        String laterJson = "{\"goal\":\"Ship M1 v2\",\"scope\":{\"included\":[\"backend\"],"
                + "\"excluded\":[]},\"requirements\":[{\"id\":\"R1\","
                + "\"description\":\"handoff\",\"decisionStatus\":\"PROPOSED\"}],"
                + "\"scenarios\":[{\"id\":\"S1\",\"requirementIds\":[\"R1\"],"
                + "\"given\":\"g\",\"when\":\"w\",\"then\":\"t\"}],"
                + "\"constraints\":[],\"openQuestions\":[]}";
        WorkbenchContextCandidate second = WorkbenchContextCandidate.collectDraft(
                "cand-2", WORKBENCH_ID, "art-1", "stage-analysis", "run-src-2",
                StageDeliveryContract.REQUIREMENTS_V1, "Requirements",
                "summary-v2", laterJson, "# Requirements v2\n",
                "managed-markdown@1", NOW.plusSeconds(1));
        WorkbenchContextRevision v2 = context.publishManagedRevision(
                second, 2L, OWNER, NOW.plusSeconds(1), 1L);

        assertEquals(2L, context.getVersion());
        assertEquals(2L, v2.getRevision());
        assertEquals(v1Hash, v1.getContentHash());
        assertEquals(v1Json, v1.getCanonicalJson());
        assertTrue(!v1Hash.equals(v2.getContentHash()));
    }

    @Test
    void should_RejectPublish_When_ContextVersionConflicts_T24() {
        WorkbenchContext context = WorkbenchContext.createEmpty(WORKBENCH_ID);
        WorkbenchContextCandidate candidate = draftCandidate();

        WorkbenchDomainException failure = assertThrows(
                WorkbenchDomainException.class,
                () -> context.publishManagedRevision(
                        candidate, 1L, OWNER, NOW, 1L));

        assertEquals(WorkbenchErrorCode.WORKBENCH_HANDOFF_VERSION_CONFLICT,
                failure.getCode());
        assertEquals(0L, context.getVersion());
        assertEquals(WorkbenchContextCandidateStatus.DRAFT, candidate.getStatus());
    }

    @Test
    void should_BindStageRunInputWithDeterministicBindingHash() {
        WorkbenchContextCandidate candidate = draftCandidate();
        WorkbenchContextRevision revision = WorkbenchContext.createEmpty(WORKBENCH_ID)
                .publishManagedRevision(candidate, 1L, OWNER, NOW, 0L);

        StageRunInput input = StageRunInput.bind(
                "run-1", revision, "stage-design", 1L, "handoff-1");

        assertEquals(revision.getContentHash(), input.getContentHash());
        assertTrue(input.getBindingHash().matches("[0-9a-f]{64}"));
        BoundStageInputContent bound = input.toBoundContent(revision);
        assertTrue(bound.promptText().contains(revision.getCanonicalJson()));
    }

    @Test
    void should_KeepBoundV1InputStable_When_NewCandidateAppears_T10() {
        WorkbenchContext context = WorkbenchContext.createEmpty(WORKBENCH_ID);
        WorkbenchContextCandidate first = draftCandidate();
        WorkbenchContextRevision v1 = context.publishManagedRevision(
                first, 1L, OWNER, NOW, 0L);
        StageRunInput boundV1 = StageRunInput.bind(
                "run-design-v1", v1, "stage-design", 1L, "handoff-1");
        String boundHash = boundV1.getContentHash();
        String bindingHash = boundV1.getBindingHash();
        String v1Json = v1.getCanonicalJson();

        String laterJson = "{\"goal\":\"Ship M1 revised\",\"scope\":{\"included\":[\"backend\"],"
                + "\"excluded\":[]},\"requirements\":[{\"id\":\"R1\","
                + "\"description\":\"handoff v2\",\"decisionStatus\":\"PROPOSED\"}],"
                + "\"scenarios\":[{\"id\":\"S1\",\"requirementIds\":[\"R1\"],"
                + "\"given\":\"g\",\"when\":\"w\",\"then\":\"t\"}],"
                + "\"constraints\":[],\"openQuestions\":[]}";
        WorkbenchContextCandidate second = WorkbenchContextCandidate.collectDraft(
                "cand-2", WORKBENCH_ID, "art-1", "stage-analysis", "run-src-2",
                StageDeliveryContract.REQUIREMENTS_V1, "Requirements",
                "summary-v2", laterJson, "# Requirements v2\n",
                "managed-markdown@1", NOW.plusSeconds(1));

        assertEquals(WorkbenchContextCandidateStatus.DRAFT, second.getStatus());
        assertEquals(boundHash, boundV1.getContentHash());
        assertEquals(bindingHash, boundV1.getBindingHash());
        assertEquals(1L, boundV1.getRevision());
        assertEquals(v1Json, v1.getCanonicalJson());
        assertEquals(v1.getContentHash(),
                StageRunInput.bind(
                        "run-design-v1-reread", v1, "stage-design", 1L, "handoff-1")
                        .getContentHash());

        WorkbenchContextRevision v2 = context.publishManagedRevision(
                second, 2L, OWNER, NOW.plusSeconds(2), 1L);
        StageRunInput boundV2 = StageRunInput.bind(
                "run-design-v2", v2, "stage-design", 2L, "handoff-2");
        assertEquals(2L, boundV2.getRevision());
        assertTrue(!boundHash.equals(boundV2.getContentHash()));
        assertEquals(v1Json, v1.getCanonicalJson());
        assertEquals(boundHash, boundV1.getContentHash());
    }

    @Test
    void should_Reject_When_CandidateVersionConflicts_T24() {
        WorkbenchContextCandidate candidate = draftCandidate();
        assertEquals(0L, candidate.getVersion());

        WorkbenchDomainException staleExpected = assertThrows(
                WorkbenchDomainException.class,
                () -> candidate.requireExactVersion(9L));
        assertEquals(WorkbenchErrorCode.VERSION_CONFLICT, staleExpected.getCode());

        WorkbenchContext context = WorkbenchContext.createEmpty(WORKBENCH_ID);
        context.publishManagedRevision(candidate, 1L, OWNER, NOW, 0L);
        assertEquals(1L, candidate.getVersion());

        WorkbenchDomainException afterPublish = assertThrows(
                WorkbenchDomainException.class,
                () -> candidate.requireExactVersion(0L));
        assertEquals(WorkbenchErrorCode.VERSION_CONFLICT, afterPublish.getCode());
        candidate.requireExactVersion(1L);
    }

    private WorkbenchContextCandidate draftCandidate() {
        String json = "{\"goal\":\"Ship M1\",\"scope\":{\"included\":[\"backend\"],"
                + "\"excluded\":[]},\"requirements\":[{\"id\":\"R1\","
                + "\"description\":\"handoff\",\"decisionStatus\":\"PROPOSED\"}],"
                + "\"scenarios\":[{\"id\":\"S1\",\"requirementIds\":[\"R1\"],"
                + "\"given\":\"g\",\"when\":\"w\",\"then\":\"t\"}],"
                + "\"constraints\":[],\"openQuestions\":[]}";
        return WorkbenchContextCandidate.collectDraft(
                "cand-1", WORKBENCH_ID, "art-1", "stage-analysis", "run-src-1",
                StageDeliveryContract.REQUIREMENTS_V1, "Requirements",
                "summary", json, "# Requirements\n", "managed-markdown@1", NOW);
    }
}
