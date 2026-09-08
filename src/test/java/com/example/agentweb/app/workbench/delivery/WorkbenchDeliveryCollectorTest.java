package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.config.workbench.WorkbenchDeliveryProperties;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.chatrun.ExecutionContextReference;
import com.example.agentweb.domain.chatrun.RunOrigin;
import com.example.agentweb.domain.workbench.Workbench;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.WorkbenchRepository;
import com.example.agentweb.domain.workbench.WorkbenchStageRunSnapshot;
import com.example.agentweb.domain.workbench.WorkbenchStageRunSnapshotRepository;
import com.example.agentweb.domain.workbench.WorkbenchStatus;
import com.example.agentweb.domain.workbench.delivery.DeliveryCollectionStatus;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidateRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollection;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollectionRepository;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageSnapshot;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T4：收集器对有效／缺块／多块的候选与回执结果。
 *
 * @author alex
 * @since 2026-09-08
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WorkbenchDeliveryCollectorTest {

    private static final Instant NOW = Instant.parse("2026-09-08T14:00:00Z");
    private static final String RUN_ID = "run-collect-1";
    private static final WorkbenchId WORKBENCH_ID = WorkbenchId.of("wb-1");

    @Mock private WorkbenchDeliveryProperties deliveryProperties;
    @Mock private ChatRunRepository runRepository;
    @Mock private WorkbenchStageRunSnapshotRepository snapshotRepository;
    @Mock private WorkbenchRepository workbenchRepository;
    @Mock private WorkbenchDeliveryCollectionRepository collectionRepository;
    @Mock private WorkbenchContextCandidateRepository candidateRepository;
    @Mock private JdbcTemplate jdbc;
    @Mock private WorkbenchStageRunSnapshot snapshot;
    @Mock private Workbench workbench;
    @Mock private WorkbenchStageState stageState;
    @Mock private WorkbenchStageSnapshot stageSnapshot;

    private WorkbenchDeliveryCollector collector;

    @BeforeEach
    void setUp() {
        collector = new WorkbenchDeliveryCollector(
                deliveryProperties, runRepository, snapshotRepository,
                workbenchRepository, collectionRepository, candidateRepository,
                jdbc, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void should_InsertCandidate_When_SingleValidBlock() {
        stubCommonPath();
        stubAssistantContent("```delivery:requirements.v1\n{\"goal\":\"ship\"}\n```");
        when(candidateRepository.findBySourceRunContractHash(
                anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());

        collector.collectInNewTransaction(RUN_ID);

        verify(candidateRepository).insert(any(WorkbenchContextCandidate.class));
        ArgumentCaptor<WorkbenchDeliveryCollection> receipt =
                ArgumentCaptor.forClass(WorkbenchDeliveryCollection.class);
        verify(collectionRepository).insert(receipt.capture());
        assertEquals(DeliveryCollectionStatus.DONE, receipt.getValue().getStatus());
    }

    @Test
    void should_MarkInvalid_When_BlockMissing() {
        stubCommonPath();
        stubAssistantContent("no delivery block");

        collector.collectInNewTransaction(RUN_ID);

        verify(candidateRepository, never()).insert(any());
        ArgumentCaptor<WorkbenchDeliveryCollection> receipt =
                ArgumentCaptor.forClass(WorkbenchDeliveryCollection.class);
        verify(collectionRepository).insert(receipt.capture());
        assertEquals(DeliveryCollectionStatus.INVALID, receipt.getValue().getStatus());
        assertEquals("DELIVERY_BLOCK_MISSING", receipt.getValue().getErrorCode());
        assertNull(receipt.getValue().getCandidateId());
    }

    @Test
    void should_MarkInvalid_When_MultipleBlocks() {
        stubCommonPath();
        stubAssistantContent(
                "```delivery:requirements.v1\n{}\n```\n"
                        + "```delivery:requirements.v1\n{\"a\":1}\n```");

        collector.collectInNewTransaction(RUN_ID);

        verify(candidateRepository, never()).insert(any());
        ArgumentCaptor<WorkbenchDeliveryCollection> receipt =
                ArgumentCaptor.forClass(WorkbenchDeliveryCollection.class);
        verify(collectionRepository).insert(receipt.capture());
        assertEquals(DeliveryCollectionStatus.INVALID, receipt.getValue().getStatus());
        assertEquals("DELIVERY_BLOCK_MULTIPLE", receipt.getValue().getErrorCode());
    }

    @Test
    void should_SkipCollect_When_DeliveryDisabled_T22() {
        when(deliveryProperties.isEnabled()).thenReturn(false);

        collector.collectAfterCommit(RUN_ID);

        verify(collectionRepository, never()).findByRunId(anyString());
        verify(runRepository, never()).findById(any());
        verify(candidateRepository, never()).insert(any());
    }

    @Test
    void should_SkipReparse_When_DoneReceiptAlreadyExists_T22() {
        when(collectionRepository.findByRunId(RUN_ID)).thenReturn(Optional.of(
                WorkbenchDeliveryCollection.done(
                        RUN_ID, StageDeliveryContract.REQUIREMENTS_V1,
                        "cand-existing", 1, NOW)));

        collector.collectInNewTransaction(RUN_ID);

        verify(runRepository, never()).findById(any());
        verify(candidateRepository, never()).insert(any());
        verify(collectionRepository, never()).insert(any());
        verify(collectionRepository, never()).update(any());
    }

    @Test
    void should_SkipReparse_When_InvalidReceiptAlreadyExists_T22() {
        when(collectionRepository.findByRunId(RUN_ID)).thenReturn(Optional.of(
                WorkbenchDeliveryCollection.invalid(
                        RUN_ID, StageDeliveryContract.REQUIREMENTS_V1,
                        "DELIVERY_BLOCK_MISSING", 1, NOW)));

        collector.collectInNewTransaction(RUN_ID);

        verify(runRepository, never()).findById(any());
        verify(candidateRepository, never()).insert(any());
        verify(collectionRepository, never()).insert(any());
        verify(collectionRepository, never()).update(any());
    }

    @Test
    void should_ReuseExistingCandidate_When_DuplicateTerminalCollect_T13_T22() {
        stubCommonPath();
        stubAssistantContent("```delivery:requirements.v1\n{\"goal\":\"ship\"}\n```");
        WorkbenchContextCandidate existing = WorkbenchContextCandidate.collectDraft(
                "cand-existing", WORKBENCH_ID, "art-1", "stage-a", RUN_ID,
                StageDeliveryContract.REQUIREMENTS_V1, "t", "s",
                "{\"goal\":\"ship\"}", "#", "managed-markdown@1", NOW);
        when(candidateRepository.findBySourceRunContractHash(
                anyString(), anyString(), anyString()))
                .thenReturn(Optional.of(existing));

        collector.collectInNewTransaction(RUN_ID);

        verify(candidateRepository, never()).insert(any());
        ArgumentCaptor<WorkbenchDeliveryCollection> receipt =
                ArgumentCaptor.forClass(WorkbenchDeliveryCollection.class);
        verify(collectionRepository).insert(receipt.capture());
        assertEquals(DeliveryCollectionStatus.DONE, receipt.getValue().getStatus());
        assertEquals("cand-existing", receipt.getValue().getCandidateId());
    }

    @Test
    void should_SwallowCollectFailure_When_AfterCommitHook_T22() {
        when(deliveryProperties.isEnabled()).thenReturn(true);
        when(collectionRepository.findByRunId(RUN_ID))
                .thenThrow(new IllegalStateException("boom"));

        collector.collectAfterCommit(RUN_ID);

        verify(collectionRepository).findByRunId(RUN_ID);
        verify(candidateRepository, never()).insert(any());
    }

    private void stubCommonPath() {
        ChatRun run = ChatRun.submit(
                ChatRunId.of(RUN_ID), "session-1", 1L, "idem-1", false,
                RunOrigin.WORKBENCH,
                ExecutionContextReference.of("ctx", RUN_ID),
                NOW.minusSeconds(10));
        run.start(NOW.minusSeconds(5));
        run.succeed(42L, 0, NOW);
        when(runRepository.findById(ChatRunId.of(RUN_ID)))
                .thenReturn(Optional.of(run));
        when(collectionRepository.findByRunId(RUN_ID)).thenReturn(Optional.empty());
        when(snapshotRepository.findByRunId(RUN_ID)).thenReturn(Optional.of(snapshot));
        when(snapshot.getWorkbenchId()).thenReturn(WORKBENCH_ID);
        when(snapshot.getStageInstanceIdentifier()).thenReturn("stage-a");
        when(snapshot.getStageSnapshotHash()).thenReturn("snap-hash");
        when(workbenchRepository.findById(WORKBENCH_ID))
                .thenReturn(Optional.of(workbench));
        when(workbench.getStatus()).thenReturn(WorkbenchStatus.ACTIVE);
        when(workbench.stage("stage-a")).thenReturn(stageState);
        when(stageState.getSnapshot()).thenReturn(stageSnapshot);
        when(stageSnapshot.getSnapshotHash()).thenReturn("snap-hash");
        when(stageSnapshot.getDeliveryContract()).thenReturn(StageDeliveryContract.of(
                null, StageDeliveryContract.REQUIREMENTS_V1));
    }

    @SuppressWarnings("unchecked")
    private void stubAssistantContent(String content) {
        when(jdbc.query(contains("chat_message"), any(RowMapper.class), eq(42L)))
                .thenReturn(Collections.singletonList(content));
    }
}
