package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.config.workbench.WorkbenchDeliveryProperties;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.chatrun.ExecutionContextReference;
import com.example.agentweb.domain.chatrun.RunOrigin;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollection;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollectionCursor;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollectionCursorRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollectionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T22：补收集扫描开关、游标绕回与到期重试。
 *
 * @author alex
 * @since 2026-09-08
 */
@ExtendWith(MockitoExtension.class)
class WorkbenchDeliveryRecollectionServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-08T18:00:00Z");

    @Mock private WorkbenchDeliveryProperties deliveryProperties;
    @Mock private WorkbenchDeliveryCollectionRepository collectionRepository;
    @Mock private WorkbenchDeliveryCollectionCursorRepository cursorRepository;
    @Mock private WorkbenchDeliveryCollector collector;
    @Mock private ChatRunRepository runRepository;

    private WorkbenchDeliveryRecollectionService service;

    @BeforeEach
    void setUp() {
        service = new WorkbenchDeliveryRecollectionService(
                deliveryProperties, collectionRepository, cursorRepository,
                collector, runRepository, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void should_SkipAllScans_When_DeliveryDisabled_T16() {
        when(deliveryProperties.isEnabled()).thenReturn(false);

        service.scanUncollectedAndRetries();

        verify(collectionRepository, never()).findUncollectedSucceededRunIds(
                anyLong(), anyString(), anyInt());
        verify(collectionRepository, never()).findDueRetries(any(), anyInt());
        verify(collector, never()).collectInNewTransaction(anyString());
    }

    @Test
    void should_CollectUncollectedBatch_AndAdvanceCursor() {
        when(deliveryProperties.isEnabled()).thenReturn(true);
        when(cursorRepository.find(WorkbenchDeliveryCollectionCursor.DEFAULT_NAME))
                .thenReturn(Optional.empty());
        when(collectionRepository.findUncollectedSucceededRunIds(
                0L, WorkbenchDeliveryCollectionCursor.START_RUN_ID, 100))
                .thenReturn(Collections.singletonList("run-a"));
        ChatRun run = succeededRun("run-a", NOW.minusSeconds(10));
        when(runRepository.findById(ChatRunId.of("run-a")))
                .thenReturn(Optional.of(run));
        when(collectionRepository.findDueRetries(NOW, 100))
                .thenReturn(Collections.emptyList());

        service.scanUncollectedAndRetries();

        verify(collector).collectInNewTransaction("run-a");
        ArgumentCaptor<WorkbenchDeliveryCollectionCursor> cursor =
                ArgumentCaptor.forClass(WorkbenchDeliveryCollectionCursor.class);
        verify(cursorRepository).upsert(cursor.capture());
        assertEquals(run.getFinishedAt().toEpochMilli(),
                cursor.getValue().getLastFinishedAt());
        assertEquals("run-a", cursor.getValue().getLastRunId());
    }

    @Test
    void should_WrapCursor_When_AdvancedCursorReturnsEmptyThenFindEarlier() {
        when(deliveryProperties.isEnabled()).thenReturn(true);
        WorkbenchDeliveryCollectionCursor advanced =
                WorkbenchDeliveryCollectionCursor.of(
                        WorkbenchDeliveryCollectionCursor.DEFAULT_NAME,
                        1_000L, "run-late", NOW.toEpochMilli());
        when(cursorRepository.find(WorkbenchDeliveryCollectionCursor.DEFAULT_NAME))
                .thenReturn(Optional.of(advanced));
        when(collectionRepository.findUncollectedSucceededRunIds(
                1_000L, "run-late", 100))
                .thenReturn(Collections.emptyList());
        when(collectionRepository.findUncollectedSucceededRunIds(
                0L, WorkbenchDeliveryCollectionCursor.START_RUN_ID, 100))
                .thenReturn(Collections.singletonList("run-early"));
        ChatRun run = succeededRun("run-early", NOW.minusSeconds(30));
        when(runRepository.findById(ChatRunId.of("run-early")))
                .thenReturn(Optional.of(run));
        when(collectionRepository.findDueRetries(NOW, 100))
                .thenReturn(Collections.emptyList());

        service.scanUncollectedAndRetries();

        verify(collector).collectInNewTransaction("run-early");
        verify(cursorRepository).upsert(any(WorkbenchDeliveryCollectionCursor.class));
    }

    @Test
    void should_RetryDuePending_AndIgnoreWhenEmpty() {
        when(deliveryProperties.isEnabled()).thenReturn(true);
        when(cursorRepository.find(anyString())).thenReturn(Optional.empty());
        when(collectionRepository.findUncollectedSucceededRunIds(
                anyLong(), anyString(), anyInt()))
                .thenReturn(Collections.emptyList());
        WorkbenchDeliveryCollection due = WorkbenchDeliveryCollection.retryPending(
                "run-retry", "requirements.v1", "TEMP", 1,
                NOW.minusSeconds(1), NOW.minusSeconds(5));
        when(collectionRepository.findDueRetries(NOW, 100))
                .thenReturn(Collections.singletonList(due));

        service.scanUncollectedAndRetries();

        verify(collector).collectInNewTransaction("run-retry");
        verify(collector, never()).collectInNewTransaction(eq("run-done"));
    }

    @Test
    void should_ContinueBatch_When_SingleCollectThrows() {
        when(deliveryProperties.isEnabled()).thenReturn(true);
        when(cursorRepository.find(anyString())).thenReturn(Optional.empty());
        when(collectionRepository.findUncollectedSucceededRunIds(
                0L, WorkbenchDeliveryCollectionCursor.START_RUN_ID, 100))
                .thenReturn(Arrays.asList("run-1", "run-2"));
        org.mockito.Mockito.doThrow(new IllegalStateException("boom"))
                .when(collector).collectInNewTransaction("run-1");
        when(runRepository.findById(ChatRunId.of("run-1")))
                .thenReturn(Optional.of(succeededRun("run-1", NOW.minusSeconds(20))));
        when(runRepository.findById(ChatRunId.of("run-2")))
                .thenReturn(Optional.of(succeededRun("run-2", NOW.minusSeconds(10))));
        when(collectionRepository.findDueRetries(NOW, 100))
                .thenReturn(Collections.emptyList());

        service.scanUncollectedAndRetries();

        verify(collector).collectInNewTransaction("run-1");
        verify(collector).collectInNewTransaction("run-2");
    }

    private static ChatRun succeededRun(String runId, Instant finishedAt) {
        ChatRun run = ChatRun.submit(
                ChatRunId.of(runId), "session-1", 1L, "idem-" + runId, false,
                RunOrigin.WORKBENCH,
                ExecutionContextReference.of("ctx", runId),
                finishedAt.minusSeconds(5));
        run.start(finishedAt.minusSeconds(4));
        run.succeed(9L, 0, finishedAt);
        return run;
    }
}
