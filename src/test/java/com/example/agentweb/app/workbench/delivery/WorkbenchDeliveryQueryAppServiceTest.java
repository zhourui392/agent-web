package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.app.workbench.WorkbenchNotFoundException;
import com.example.agentweb.config.workbench.WorkbenchDeliveryProperties;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.Workbench;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.WorkbenchRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidateRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRevisionRepository;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T11：交付读模型 Owner 边界与不存在投影。
 *
 * @author alex
 * @since 2026-09-08
 */
@ExtendWith(MockitoExtension.class)
class WorkbenchDeliveryQueryAppServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-08T19:00:00Z");
    private static final OwnerReference OWNER =
            OwnerReference.of("owner-a", "Alex");
    private static final OwnerReference OTHER =
            OwnerReference.of("owner-b", "Blake");
    private static final WorkbenchId WORKBENCH_ID = WorkbenchId.of("wb-1");

    @Mock private WorkbenchDeliveryProperties deliveryProperties;
    @Mock private WorkbenchRepository workbenchRepository;
    @Mock private WorkbenchContextRepository contextRepository;
    @Mock private WorkbenchContextCandidateRepository candidateRepository;
    @Mock private WorkbenchContextRevisionRepository revisionRepository;
    @Mock private Workbench workbench;

    private WorkbenchDeliveryQueryAppService service;

    @BeforeEach
    void setUp() {
        service = new WorkbenchDeliveryQueryAppService(
                deliveryProperties, workbenchRepository, contextRepository,
                candidateRepository, revisionRepository);
        when(deliveryProperties.isEnabled()).thenReturn(true);
    }

    @Test
    void should_Reject_When_CallerIsNotOwner() {
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.of(workbench));
        org.mockito.Mockito.doThrow(new WorkbenchDomainException(
                        WorkbenchErrorCode.OWNER_REQUIRED, "not owner"))
                .when(workbench).requireOwnedBy(OTHER);

        WorkbenchDomainException failure = assertThrows(
                WorkbenchDomainException.class,
                () -> service.findCandidate(OTHER, WORKBENCH_ID, "cand-1"));

        assertEquals(WorkbenchErrorCode.OWNER_REQUIRED, failure.getCode());
        verify(candidateRepository, never()).findById("cand-1");
    }

    @Test
    void should_ReturnEmpty_When_CandidateBelongsToOtherWorkbench() {
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.of(workbench));
        WorkbenchContextCandidate foreign = WorkbenchContextCandidate.collectDraft(
                "cand-1", WorkbenchId.of("wb-other"), "art-1", "stage-a", "run-1",
                StageDeliveryContract.REQUIREMENTS_V1, "t", "s",
                "{\"goal\":\"x\"}", "#", "managed-markdown@1", NOW);
        when(candidateRepository.findById("cand-1"))
                .thenReturn(Optional.of(foreign));

        assertTrue(service.findCandidate(OWNER, WORKBENCH_ID, "cand-1").isEmpty());
        verify(workbench).requireOwnedBy(OWNER);
    }

    @Test
    void should_FailClosed_When_WorkbenchMissing() {
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.empty());

        assertThrows(WorkbenchNotFoundException.class,
                () -> service.findCandidate(OWNER, WORKBENCH_ID, "cand-1"));
        verify(candidateRepository, never()).findById("cand-1");
    }
}
