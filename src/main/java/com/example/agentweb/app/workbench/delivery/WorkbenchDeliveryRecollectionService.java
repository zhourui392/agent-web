package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.config.workbench.WorkbenchDeliveryProperties;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollection;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollectionCursor;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollectionCursorRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollectionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

/**
 * 补收集扫描：未回执 SUCCEEDED Run 与到期 RETRY_PENDING；不重启 CLI。
 *
 * @author alex
 * @since 2026-09-08
 */
@Service
public class WorkbenchDeliveryRecollectionService {

    private static final Logger log =
            LoggerFactory.getLogger(WorkbenchDeliveryRecollectionService.class);
    private static final int BATCH_SIZE = 100;

    private final WorkbenchDeliveryProperties deliveryProperties;
    private final WorkbenchDeliveryCollectionRepository collectionRepository;
    private final WorkbenchDeliveryCollectionCursorRepository cursorRepository;
    private final WorkbenchDeliveryCollector collector;
    private final ChatRunRepository runRepository;
    private final Clock clock;

    public WorkbenchDeliveryRecollectionService(
            WorkbenchDeliveryProperties deliveryProperties,
            WorkbenchDeliveryCollectionRepository collectionRepository,
            WorkbenchDeliveryCollectionCursorRepository cursorRepository,
            WorkbenchDeliveryCollector collector,
            ChatRunRepository runRepository,
            Clock clock) {
        this.deliveryProperties = Objects.requireNonNull(
                deliveryProperties, "deliveryProperties");
        this.collectionRepository = Objects.requireNonNull(
                collectionRepository, "collectionRepository");
        this.cursorRepository = Objects.requireNonNull(
                cursorRepository, "cursorRepository");
        this.collector = Objects.requireNonNull(collector, "collector");
        this.runRepository = Objects.requireNonNull(runRepository, "runRepository");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public void scanUncollectedAndRetries() {
        if (!deliveryProperties.isEnabled()) {
            return;
        }
        scanUncollected();
        scanDueRetries();
    }

    void scanUncollected() {
        WorkbenchDeliveryCollectionCursor cursor = cursorRepository
                .find(WorkbenchDeliveryCollectionCursor.DEFAULT_NAME)
                .orElseGet(() -> WorkbenchDeliveryCollectionCursor.initial(
                        WorkbenchDeliveryCollectionCursor.DEFAULT_NAME));
        List<String> batch = collectionRepository.findUncollectedSucceededRunIds(
                cursor.getLastFinishedAt(), cursor.getLastRunId(), BATCH_SIZE);
        if (batch.isEmpty()
                && (cursor.getLastFinishedAt() > 0L
                || !cursor.getLastRunId().isEmpty())) {
            batch = collectionRepository.findUncollectedSucceededRunIds(
                    0L, WorkbenchDeliveryCollectionCursor.START_RUN_ID, BATCH_SIZE);
            cursor = WorkbenchDeliveryCollectionCursor.initial(
                    WorkbenchDeliveryCollectionCursor.DEFAULT_NAME);
        }
        if (batch.isEmpty()) {
            return;
        }
        String lastRunId = cursor.getLastRunId();
        long lastFinishedAt = cursor.getLastFinishedAt();
        for (String runId : batch) {
            try {
                collector.collectInNewTransaction(runId);
            } catch (RuntimeException failure) {
                log.warn("delivery recollection failed for run {}: {}",
                        runId, failure.toString());
            }
            ChatRun run = runRepository.findById(ChatRunId.of(runId)).orElse(null);
            if (run != null && run.getFinishedAt() != null) {
                lastFinishedAt = run.getFinishedAt().toEpochMilli();
                lastRunId = runId;
            }
        }
        cursorRepository.upsert(cursor.advance(
                lastFinishedAt, lastRunId, clock.instant().toEpochMilli()));
    }

    void scanDueRetries() {
        List<WorkbenchDeliveryCollection> due = collectionRepository.findDueRetries(
                clock.instant(), BATCH_SIZE);
        for (WorkbenchDeliveryCollection receipt : due) {
            try {
                collector.collectInNewTransaction(receipt.getRunId());
            } catch (RuntimeException failure) {
                log.warn("delivery retry recollection failed for run {}: {}",
                        receipt.getRunId(), failure.toString());
            }
        }
    }
}
