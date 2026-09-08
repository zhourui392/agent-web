package com.example.agentweb.app.workbench.handoff;

import com.example.agentweb.app.workbench.delivery.PendingStageRunInput;
import com.example.agentweb.app.workbench.delivery.RequirementsDocumentParser;
import com.example.agentweb.app.workbench.run.PreparedWorkbenchStageRun;
import com.example.agentweb.app.workbench.run.WorkbenchStageRunPreparationService;
import com.example.agentweb.app.workbench.run.WorkbenchStageRunSubmissionCommitter;
import com.example.agentweb.app.workbench.run.WorkbenchStageRunSubmissionResult;
import com.example.agentweb.config.workbench.WorkbenchDeliveryProperties;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.RunMode;
import com.example.agentweb.domain.workbench.Workbench;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.WorkbenchRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContext;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidateRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRevisionRepository;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoff;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoffRepository;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageSnapshot;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageState;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 交接编排：Owner-first、幂等与就绪拒绝。
 *
 * @author alex
 * @since 2026-09-08
 */
@ExtendWith(MockitoExtension.class)
class WorkbenchDeliveryHandoffAppServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-08T13:00:00Z");
    private static final OwnerReference OWNER =
            OwnerReference.of("owner-1", "Alex");
    private static final WorkbenchId WORKBENCH_ID = WorkbenchId.of("wb-1");

    @Mock private WorkbenchDeliveryProperties deliveryProperties;
    @Mock private WorkbenchRepository workbenchRepository;
    @Mock private WorkbenchContextRepository contextRepository;
    @Mock private WorkbenchContextCandidateRepository candidateRepository;
    @Mock private WorkbenchContextRevisionRepository revisionRepository;
    @Mock private WorkbenchDeliveryHandoffRepository handoffRepository;
    @Mock private WorkbenchStageRunPreparationService preparationService;
    @Mock private WorkbenchStageRunSubmissionCommitter submissionCommitter;
    @Mock private Clock clock;
    @Mock private Workbench workbench;

    private WorkbenchDeliveryHandoffAppService service;

    @BeforeEach
    void setUp() {
        service = new WorkbenchDeliveryHandoffAppService(
                deliveryProperties, workbenchRepository, contextRepository,
                candidateRepository, revisionRepository, handoffRepository,
                preparationService, submissionCommitter,
                new RequirementsDocumentParser(new ObjectMapper()),
                clock);
        when(deliveryProperties.isEnabled()).thenReturn(true);
    }

    @Test
    void should_RejectConfirm_When_DeliveryDisabled_T16() {
        when(deliveryProperties.isEnabled()).thenReturn(false);
        WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand command =
                new WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand(
                        WORKBENCH_ID, "cand-1", 0L, 0L, 0L,
                        "stage-design", 1L, RunMode.DISCUSS_READ_ONLY,
                        "idem-off", CanonicalHashing.sha256("fp-off"));

        WorkbenchDomainException failure = assertThrows(
                WorkbenchDomainException.class,
                () -> service.confirmAndHandoff(OWNER, command));

        assertEquals(WorkbenchErrorCode.DELIVERY_DISABLED, failure.getCode());
        verify(workbenchRepository, never()).findById(any());
        verify(preparationService, never()).prepare(any(), any(), any());
        verify(submissionCommitter, never()).commit(any(), any(), any(), any());
    }

    @Test
    void should_Reject_When_RequirementsNotReady_T5() {
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.of(workbench));
        when(handoffRepository.findByIdempotencyKey(any(), any()))
                .thenReturn(Optional.empty());
        when(handoffRepository.findByTargetGeneration(any(), any(), any(Long.class)))
                .thenReturn(Optional.empty());
        String incomplete = "{\"goal\":\"\",\"scope\":{\"included\":[],"
                + "\"excluded\":[]},\"requirements\":[],\"scenarios\":[],"
                + "\"constraints\":[],\"openQuestions\":["
                + "{\"id\":\"Q1\",\"question\":\"blocker\","
                + "\"category\":\"BUSINESS\",\"blocking\":true,"
                + "\"status\":\"OPEN\"}]}";
        WorkbenchContextCandidate candidate =
                WorkbenchContextCandidate.collectDraft(
                        "cand-1", WORKBENCH_ID, "art-1", "stage-a", "run-1",
                        StageDeliveryContract.REQUIREMENTS_V1, "t", "s",
                        incomplete, "#", "managed-markdown@1", NOW);
        when(candidateRepository.findById("cand-1"))
                .thenReturn(Optional.of(candidate));

        WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand command =
                new WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand(
                        WORKBENCH_ID, "cand-1", 0L, 0L, 0L,
                        "stage-design", 1L, RunMode.DISCUSS_READ_ONLY,
                        "idem-1", CanonicalHashing.sha256("fp"));

        WorkbenchDomainException failure = assertThrows(
                WorkbenchDomainException.class,
                () -> service.confirmAndHandoff(OWNER, command));

        assertEquals(WorkbenchErrorCode.REQUIREMENTS_NOT_READY, failure.getCode());
        verify(preparationService, never()).prepare(any(), any(), any());
        verify(submissionCommitter, never()).commit(any(), any(), any(), any());
        verify(workbench).requireOwnedBy(OWNER);
    }

    @Test
    void should_Conflict_When_SameIdempotencyKeyDifferentFingerprint() {
        WorkbenchDeliveryHandoff existing = WorkbenchDeliveryHandoff.submit(
                "handoff-1", WORKBENCH_ID, "art-1", 1L,
                CanonicalHashing.sha256("body"), "stage-design", 1L,
                CanonicalHashing.sha256("fp-a"), "idem-1", "run-target",
                OWNER, NOW);
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.of(workbench));
        when(handoffRepository.findByIdempotencyKey(WORKBENCH_ID, "idem-1"))
                .thenReturn(Optional.of(existing));

        WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand command =
                new WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand(
                        WORKBENCH_ID, "cand-1", 0L, 0L, 0L,
                        "stage-design", 1L, RunMode.DISCUSS_READ_ONLY,
                        "idem-1", CanonicalHashing.sha256("fp-b"));

        WorkbenchDomainException failure = assertThrows(
                WorkbenchDomainException.class,
                () -> service.confirmAndHandoff(OWNER, command));

        assertEquals(WorkbenchErrorCode.WORKBENCH_HANDOFF_IDEMPOTENCY_CONFLICT,
                failure.getCode());
        verify(preparationService, never()).prepare(any(), any(), any());
        verify(candidateRepository, never()).findById(any());
    }

    @Test
    void should_PassReadiness_When_OnlyTechnicalOpenQuestion() {
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.of(workbench));
        when(handoffRepository.findByIdempotencyKey(any(), any()))
                .thenReturn(Optional.empty());
        when(handoffRepository.findByTargetGeneration(any(), any(), any(Long.class)))
                .thenReturn(Optional.empty());
        String ready = "{\"goal\":\"Ship\",\"scope\":{\"included\":[\"a\"],"
                + "\"excluded\":[]},\"requirements\":[{\"id\":\"R1\","
                + "\"description\":\"d\",\"decisionStatus\":\"PROPOSED\"}],"
                + "\"scenarios\":[{\"id\":\"S1\",\"requirementIds\":[\"R1\"],"
                + "\"given\":\"g\",\"when\":\"w\",\"then\":\"t\"}],"
                + "\"constraints\":[],\"openQuestions\":[{\"id\":\"q1\","
                + "\"question\":\"JDK?\",\"category\":\"TECHNICAL\","
                + "\"blocksHandoff\":true,\"status\":\"OPEN\"}]}";
        WorkbenchContextCandidate candidate =
                WorkbenchContextCandidate.collectDraft(
                        "cand-tech", WORKBENCH_ID, "art-1", "stage-a", "run-1",
                        StageDeliveryContract.REQUIREMENTS_V1, "t", "s",
                        ready, "#", "managed-markdown@1", NOW);
        when(candidateRepository.findById("cand-tech"))
                .thenReturn(Optional.of(candidate));
        when(workbench.stage("stage-design")).thenThrow(
                new WorkbenchDomainException(
                        WorkbenchErrorCode.STAGE_NOT_FOUND, "missing stage"));

        WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand command =
                new WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand(
                        WORKBENCH_ID, "cand-tech", 0L, 0L, 0L,
                        "stage-design", 1L, RunMode.DISCUSS_READ_ONLY,
                        "idem-tech", CanonicalHashing.sha256("fp-tech"));

        WorkbenchDomainException failure = assertThrows(
                WorkbenchDomainException.class,
                () -> service.confirmAndHandoff(OWNER, command));

        assertEquals(WorkbenchErrorCode.STAGE_NOT_FOUND, failure.getCode());
        verify(preparationService, never()).prepare(any(), any(), any());
    }

    @Test
    void should_ReplayIdempotentHandoff_WithoutCreatingSecondRun_T8() {
        WorkbenchDeliveryHandoff existing = WorkbenchDeliveryHandoff.submit(
                "handoff-1", WORKBENCH_ID, "art-1", 1L,
                CanonicalHashing.sha256("body"), "stage-design", 1L,
                CanonicalHashing.sha256("fp"), "idem-1", "run-target",
                OWNER, NOW);
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.of(workbench));
        when(workbench.getVersion()).thenReturn(3L);
        when(handoffRepository.findByIdempotencyKey(WORKBENCH_ID, "idem-1"))
                .thenReturn(Optional.of(existing));

        WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand command =
                new WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand(
                        WORKBENCH_ID, "cand-1", 0L, 0L, 0L,
                        "stage-design", 1L, RunMode.DISCUSS_READ_ONLY,
                        "idem-1", CanonicalHashing.sha256("fp"));

        WorkbenchDeliveryHandoffAppService.WorkbenchDeliveryHandoffResult first =
                service.confirmAndHandoff(OWNER, command);
        WorkbenchDeliveryHandoffAppService.WorkbenchDeliveryHandoffResult second =
                service.confirmAndHandoff(OWNER, command);

        assertTrue(first.replayed());
        assertTrue(second.replayed());
        assertEquals("handoff-1", first.handoff().getHandoffId());
        assertEquals("run-target", first.handoff().getTargetRunId());
        assertEquals(first.handoff().getHandoffId(), second.handoff().getHandoffId());
        assertEquals(first.handoff().getTargetRunId(),
                second.handoff().getTargetRunId());
        verify(candidateRepository, never()).findById(any());
        verify(preparationService, never()).prepare(any(), any(), any());
        verify(submissionCommitter, never()).commit(any(), any(), any(), any());
        verify(handoffRepository, never()).insert(any());
        verify(workbench, times(2)).requireOwnedBy(OWNER);
    }

    @Test
    void should_ConfirmPublishBindAndSubmit_When_RequirementsReady_T6() {
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.of(workbench));
        when(handoffRepository.findByIdempotencyKey(any(), any()))
                .thenReturn(Optional.empty());
        when(handoffRepository.findByTargetGeneration(any(), any(), any(Long.class)))
                .thenReturn(Optional.empty());
        String ready = readyRequirementsJson();
        WorkbenchContextCandidate candidate =
                WorkbenchContextCandidate.collectDraft(
                        "cand-ready", WORKBENCH_ID, "art-req", "stage-a", "run-src",
                        StageDeliveryContract.REQUIREMENTS_V1, "Requirements",
                        "summary", ready, "# Requirements", "managed-markdown@1", NOW);
        when(candidateRepository.findById("cand-ready"))
                .thenReturn(Optional.of(candidate));
        when(candidateRepository.findMaxRevision(WORKBENCH_ID, "art-req"))
                .thenReturn(Optional.empty());

        WorkbenchStageState targetStage = mock(WorkbenchStageState.class);
        WorkbenchStageSnapshot targetSnapshot = mock(WorkbenchStageSnapshot.class);
        when(workbench.stage("stage-design")).thenReturn(targetStage);
        when(targetStage.getSnapshot()).thenReturn(targetSnapshot);
        when(targetSnapshot.getDeliveryContract()).thenReturn(
                StageDeliveryContract.of(
                        StageDeliveryContract.REQUIREMENTS_V1,
                        StageDeliveryContract.TECHNICAL_DESIGN_V1));
        when(targetSnapshot.getExecutionDefaults()).thenReturn(null);

        WorkbenchContext context = WorkbenchContext.createEmpty(WORKBENCH_ID);
        when(contextRepository.findByWorkbenchId(WORKBENCH_ID))
                .thenReturn(Optional.of(context));
        when(clock.instant()).thenReturn(NOW);

        PreparedWorkbenchStageRun prepared = mock(PreparedWorkbenchStageRun.class);
        when(preparationService.prepare(eq(OWNER), any(), any()))
                .thenReturn(prepared);

        java.util.concurrent.atomic.AtomicReference<WorkbenchDeliveryHandoff>
                inserted = new java.util.concurrent.atomic.AtomicReference<>();
        org.mockito.Mockito.doAnswer(invocation -> {
            inserted.set(invocation.getArgument(0));
            return null;
        }).when(handoffRepository).insert(any(WorkbenchDeliveryHandoff.class));
        when(handoffRepository.findById(any())).thenAnswer(
                invocation -> Optional.ofNullable(inserted.get()));

        WorkbenchStageRunSubmissionResult submission =
                mock(WorkbenchStageRunSubmissionResult.class);
        when(submission.getWorkbenchVersion()).thenReturn(7L);
        when(submissionCommitter.commit(eq(OWNER), eq(prepared), any(), any()))
                .thenAnswer(invocation -> {
                    Runnable beforePersist = invocation.getArgument(2);
                    beforePersist.run();
                    @SuppressWarnings("unchecked")
                    java.util.function.Consumer<String> afterRun =
                            invocation.getArgument(3);
                    afterRun.accept("run-design-1");
                    return submission;
                });

        WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand command =
                new WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand(
                        WORKBENCH_ID, "cand-ready", 0L, 0L, 3L,
                        "stage-design", 1L, RunMode.DISCUSS_READ_ONLY,
                        "idem-ready", CanonicalHashing.sha256("fp-ready"));

        WorkbenchDeliveryHandoffAppService.WorkbenchDeliveryHandoffResult result =
                service.confirmAndHandoff(OWNER, command);

        assertTrue(!result.replayed());
        assertEquals(7L, result.workbenchVersion());
        ArgumentCaptor<PendingStageRunInput> pending =
                ArgumentCaptor.forClass(PendingStageRunInput.class);
        verify(preparationService).prepare(eq(OWNER), any(), pending.capture());
        assertEquals("art-req", pending.getValue().getBoundContent().getArtifactId());
        assertEquals(1L, pending.getValue().getBoundContent().getRevision());
        assertEquals(candidate.getContentHash(),
                pending.getValue().getBoundContent().getContentHash());
        assertTrue(pending.getValue().getBoundContent().getCanonicalJson()
                .contains("Ship M1"));
        verify(revisionRepository).insert(any());
        verify(candidateRepository).update(any(WorkbenchContextCandidate.class), eq(0L));
        verify(contextRepository).update(any(WorkbenchContext.class), eq(0L));
        WorkbenchDeliveryHandoff handoff = inserted.get();
        assertEquals("run-design-1", handoff.getTargetRunId());
        assertEquals("art-req", handoff.getArtifactId());
        assertEquals(1L, handoff.getArtifactRevision());
        assertEquals(candidate.getContentHash(), handoff.getContentHash());
        assertEquals("stage-design", handoff.getTargetStageInstanceIdentifier());
        assertEquals(1L, handoff.getTargetConversationGeneration());
    }

    private static String readyRequirementsJson() {
        return "{\"goal\":\"Ship M1\",\"scope\":{\"included\":[\"backend\"],"
                + "\"excluded\":[]},\"requirements\":[{\"id\":\"R1\","
                + "\"description\":\"handoff\",\"decisionStatus\":\"PROPOSED\"}],"
                + "\"scenarios\":[{\"id\":\"S1\",\"requirementIds\":[\"R1\"],"
                + "\"given\":\"g\",\"when\":\"w\",\"then\":\"t\"}],"
                + "\"constraints\":[],\"openQuestions\":[]}";
    }
}
