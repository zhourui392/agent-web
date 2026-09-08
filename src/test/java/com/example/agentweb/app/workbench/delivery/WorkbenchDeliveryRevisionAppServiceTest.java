package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.app.workbench.delivery.WorkbenchDeliveryRevisionAppService.ReviseDeliveryCandidateCommand;
import com.example.agentweb.config.workbench.WorkbenchDeliveryProperties;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.Workbench;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.WorkbenchRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidateRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryRevisionReceipt;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryRevisionReceiptRepository;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 候选修订：就绪重检、来源保留与幂等。
 *
 * @author alex
 * @since 2026-09-08
 */
@ExtendWith(MockitoExtension.class)
class WorkbenchDeliveryRevisionAppServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-08T15:00:00Z");
    private static final OwnerReference OWNER =
            OwnerReference.of("owner-1", "Alex");
    private static final WorkbenchId WORKBENCH_ID = WorkbenchId.of("wb-1");

    @Mock private WorkbenchDeliveryProperties deliveryProperties;
    @Mock private WorkbenchRepository workbenchRepository;
    @Mock private WorkbenchContextCandidateRepository candidateRepository;
    @Mock private WorkbenchDeliveryRevisionReceiptRepository receiptRepository;
    @Mock private Workbench workbench;

    private WorkbenchDeliveryRevisionAppService service;

    @BeforeEach
    void setUp() {
        service = new WorkbenchDeliveryRevisionAppService(
                deliveryProperties, workbenchRepository, candidateRepository,
                receiptRepository,
                new RequirementsDocumentParser(new ObjectMapper()),
                Clock.fixed(NOW, ZoneOffset.UTC));
        when(deliveryProperties.isEnabled()).thenReturn(true);
    }

    @Test
    void should_CreateDraftRetainingSource_When_RequirementsReady() {
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.of(workbench));
        when(receiptRepository.findByIdempotencyKey(any(), any()))
                .thenReturn(Optional.empty());
        WorkbenchContextCandidate source = sourceCandidate(incompleteJson());
        when(candidateRepository.findById("cand-1"))
                .thenReturn(Optional.of(source));
        String ready = readyJson();
        String fingerprint = ReviseDeliveryCandidateCommand.fingerprintOf(
                "cand-1", 0L, StageDeliveryContract.REQUIREMENTS_V1, ready);

        WorkbenchContextCandidate revised = service.revise(
                OWNER,
                new ReviseDeliveryCandidateCommand(
                        WORKBENCH_ID, "cand-1", 0L, ready, "t2", "s2",
                        "idem-rev-1", fingerprint));

        assertEquals(source.getSourceRunId(), revised.getSourceRunId());
        assertEquals(source.getArtifactId(), revised.getArtifactId());
        assertEquals(source.getSourceStageInstanceIdentifier(),
                revised.getSourceStageInstanceIdentifier());
        assertEquals(ready, revised.getCanonicalJson());
        verify(candidateRepository).insert(revised);
        verify(receiptRepository).insert(any(WorkbenchDeliveryRevisionReceipt.class));
    }

    @Test
    void should_Reject_When_RequirementsNotReady() {
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.of(workbench));
        when(receiptRepository.findByIdempotencyKey(any(), any()))
                .thenReturn(Optional.empty());
        WorkbenchContextCandidate source = sourceCandidate(incompleteJson());
        when(candidateRepository.findById("cand-1"))
                .thenReturn(Optional.of(source));
        String body = incompleteJson();
        String fingerprint = ReviseDeliveryCandidateCommand.fingerprintOf(
                "cand-1", 0L, StageDeliveryContract.REQUIREMENTS_V1, body);

        WorkbenchDomainException error = assertThrows(
                WorkbenchDomainException.class,
                () -> service.revise(OWNER, new ReviseDeliveryCandidateCommand(
                        WORKBENCH_ID, "cand-1", 0L, body, null, null,
                        "idem-rev-2", fingerprint)));
        assertEquals(WorkbenchErrorCode.REQUIREMENTS_NOT_READY, error.getCode());
        verify(candidateRepository, never()).insert(any());
    }

    @Test
    void should_Replay_When_SameIdempotencyKey() {
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.of(workbench));
        String ready = readyJson();
        String fingerprint = ReviseDeliveryCandidateCommand.fingerprintOf(
                "cand-1", 0L, StageDeliveryContract.REQUIREMENTS_V1, ready);
        WorkbenchDeliveryRevisionReceipt receipt =
                WorkbenchDeliveryRevisionReceipt.create(
                        WORKBENCH_ID, "idem-rev-3", "cand-1", fingerprint,
                        "cand-new", NOW);
        when(receiptRepository.findByIdempotencyKey(WORKBENCH_ID, "idem-rev-3"))
                .thenReturn(Optional.of(receipt));
        WorkbenchContextCandidate existing = WorkbenchContextCandidate.collectDraft(
                "cand-new", WORKBENCH_ID, "art-1", "stage-a", "run-1",
                StageDeliveryContract.REQUIREMENTS_V1, "t", "s",
                ready, "#", "managed-markdown@1", NOW);
        when(candidateRepository.findById("cand-new"))
                .thenReturn(Optional.of(existing));

        WorkbenchContextCandidate replayed = service.revise(
                OWNER,
                new ReviseDeliveryCandidateCommand(
                        WORKBENCH_ID, "cand-1", 0L, ready, null, null,
                        "idem-rev-3", fingerprint));

        assertEquals("cand-new", replayed.getCandidateId());
        verify(candidateRepository, never()).insert(any());
    }

    private static WorkbenchContextCandidate sourceCandidate(String json) {
        return WorkbenchContextCandidate.collectDraft(
                "cand-1", WORKBENCH_ID, "art-1", "stage-a", "run-1",
                StageDeliveryContract.REQUIREMENTS_V1, "t", "s",
                json, "#", "managed-markdown@1", NOW);
    }

    private static String incompleteJson() {
        return "{\"goal\":\"\",\"scope\":{\"included\":[],\"excluded\":[]},"
                + "\"requirements\":[],\"scenarios\":[],\"constraints\":[],"
                + "\"openQuestions\":[]}";
    }

    private static String readyJson() {
        return "{\"goal\":\"ship\","
                + "\"scope\":{\"included\":[\"a\"],\"excluded\":[]},"
                + "\"requirements\":[{\"id\":\"r1\",\"description\":\"d\","
                + "\"decisionStatus\":\"PROPOSED\"}],"
                + "\"scenarios\":[{\"id\":\"s1\",\"requirementIds\":[\"r1\"],"
                + "\"given\":\"g\",\"when\":\"w\",\"then\":\"t\"}],"
                + "\"constraints\":[],\"openQuestions\":[]}";
    }
}
