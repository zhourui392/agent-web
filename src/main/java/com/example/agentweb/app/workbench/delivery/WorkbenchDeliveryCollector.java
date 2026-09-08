package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.config.workbench.WorkbenchDeliveryProperties;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.chatrun.ChatRunStatus;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.workbench.Workbench;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchRepository;
import com.example.agentweb.domain.workbench.WorkbenchStageRunSnapshot;
import com.example.agentweb.domain.workbench.WorkbenchStageRunSnapshotRepository;
import com.example.agentweb.domain.workbench.WorkbenchStatus;
import com.example.agentweb.domain.workbench.delivery.DeliveryCollectionStatus;
import com.example.agentweb.domain.workbench.delivery.ManagedArtifactContentHash;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidateRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollection;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryCollectionRepository;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Run 终态 afterCommit 协作：收集托管交付候选；失败不影响租约释放。
 *
 * @author alex
 * @since 2026-09-08
 */
@Component
public class WorkbenchDeliveryCollector {

    private static final Logger log =
            LoggerFactory.getLogger(WorkbenchDeliveryCollector.class);
    private static final String MARKDOWN_TEMPLATE = "managed-markdown@1";
    private static final Duration RETRY_BACKOFF = Duration.ofSeconds(60);

    private final WorkbenchDeliveryProperties deliveryProperties;
    private final ChatRunRepository runRepository;
    private final WorkbenchStageRunSnapshotRepository snapshotRepository;
    private final WorkbenchRepository workbenchRepository;
    private final WorkbenchDeliveryCollectionRepository collectionRepository;
    private final WorkbenchContextCandidateRepository candidateRepository;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public WorkbenchDeliveryCollector(
            WorkbenchDeliveryProperties deliveryProperties,
            ChatRunRepository runRepository,
            WorkbenchStageRunSnapshotRepository snapshotRepository,
            WorkbenchRepository workbenchRepository,
            WorkbenchDeliveryCollectionRepository collectionRepository,
            WorkbenchContextCandidateRepository candidateRepository,
            JdbcTemplate jdbc,
            Clock clock) {
        this.deliveryProperties = Objects.requireNonNull(
                deliveryProperties, "deliveryProperties");
        this.runRepository = Objects.requireNonNull(runRepository, "runRepository");
        this.snapshotRepository = Objects.requireNonNull(
                snapshotRepository, "snapshotRepository");
        this.workbenchRepository = Objects.requireNonNull(
                workbenchRepository, "workbenchRepository");
        this.collectionRepository = Objects.requireNonNull(
                collectionRepository, "collectionRepository");
        this.candidateRepository = Objects.requireNonNull(
                candidateRepository, "candidateRepository");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public void collectAfterCommit(String runId) {
        if (!deliveryProperties.isEnabled()) {
            return;
        }
        try {
            collectInNewTransaction(runId);
        } catch (RuntimeException failure) {
            log.warn("workbench delivery collection failed for run {}: {}",
                    runId, failure.toString());
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void collectInNewTransaction(String runId) {
        Optional<WorkbenchDeliveryCollection> existingReceipt =
                collectionRepository.findByRunId(runId);
        if (existingReceipt.isPresent()) {
            DeliveryCollectionStatus status = existingReceipt.get().getStatus();
            if (status == DeliveryCollectionStatus.DONE
                    || status == DeliveryCollectionStatus.INVALID) {
                return;
            }
        }
        ChatRun run = runRepository.findById(ChatRunId.of(runId))
                .orElse(null);
        if (run == null || run.getStatus() != ChatRunStatus.SUCCEEDED
                || run.getAssistantMessageId() == null) {
            return;
        }
        Optional<WorkbenchStageRunSnapshot> snapshot =
                snapshotRepository.findByRunId(runId);
        if (snapshot.isEmpty()) {
            return;
        }
        Workbench workbench = workbenchRepository
                .findById(snapshot.get().getWorkbenchId())
                .orElse(null);
        if (workbench == null
                || workbench.getStatus() == WorkbenchStatus.ARCHIVED) {
            scheduleRetry(runId, null, "WORKBENCH_NOT_OPERABLE",
                    existingReceipt, clock.instant());
            return;
        }
        StageDeliveryContract contract;
        try {
            contract = loadDeliveryContract(workbench, snapshot.get());
        } catch (RuntimeException failure) {
            scheduleRetry(runId, null, "DELIVERY_SNAPSHOT_UNAVAILABLE",
                    existingReceipt, clock.instant());
            return;
        }
        if (contract == null || contract.getOutputKind() == null
                || contract.getOutputKind().isBlank()) {
            return;
        }
        String content;
        try {
            content = loadAssistantContent(run.getAssistantMessageId());
        } catch (RuntimeException failure) {
            scheduleRetry(runId, contract.getOutputKind(),
                    "ASSISTANT_CONTENT_UNAVAILABLE", existingReceipt,
                    clock.instant());
            return;
        }
        DeliveryBlockParser.ParsedDelivery parsed =
                DeliveryBlockParser.parse(content, contract.getOutputKind());
        Instant now = clock.instant();
        int attempt = existingReceipt.map(WorkbenchDeliveryCollection::getAttemptCount)
                .orElse(0) + 1;
        if (!parsed.valid()) {
            persistTerminal(WorkbenchDeliveryCollection.invalid(
                    runId, contract.getOutputKind(), parsed.errorCode(),
                    attempt, now), existingReceipt);
            return;
        }
        try {
            Optional<WorkbenchContextCandidate> existing =
                    candidateRepository.findBySourceRunContractHash(
                            runId, parsed.contractId(),
                            ManagedArtifactContentHash.of(
                                    parsed.contractId(), parsed.canonicalJson()));
            if (existing.isPresent()) {
                persistTerminal(WorkbenchDeliveryCollection.done(
                        runId, parsed.contractId(),
                        existing.get().getCandidateId(), attempt, now),
                        existingReceipt);
                return;
            }
            String artifactId = stableArtifactId(
                    snapshot.get().getWorkbenchId().getValue(),
                    snapshot.get().getStageInstanceIdentifier(),
                    parsed.contractId());
            String candidateId = "cand-" + CanonicalHashing.sha256(
                    runId + ":" + parsed.contractId()).substring(0, 32);
            String title = "Delivery " + parsed.contractId();
            String markdown = "# " + title + "\n\n```json\n"
                    + parsed.canonicalJson() + "\n```\n";
            WorkbenchContextCandidate candidate =
                    WorkbenchContextCandidate.collectDraft(
                            candidateId, snapshot.get().getWorkbenchId(), artifactId,
                            snapshot.get().getStageInstanceIdentifier(), runId,
                            parsed.contractId(), title, null,
                            parsed.canonicalJson(), markdown, MARKDOWN_TEMPLATE, now);
            candidateRepository.insert(candidate);
            persistTerminal(WorkbenchDeliveryCollection.done(
                    runId, parsed.contractId(), candidateId, attempt, now),
                    existingReceipt);
        } catch (WorkbenchDomainException domainFailure) {
            persistTerminal(WorkbenchDeliveryCollection.invalid(
                    runId, parsed.contractId(),
                    domainFailure.getCode().name(), attempt, now),
                    existingReceipt);
        } catch (RuntimeException failure) {
            scheduleRetry(runId, parsed.contractId(), "COLLECTION_TRANSIENT",
                    existingReceipt, now);
        }
    }

    private void persistTerminal(
            WorkbenchDeliveryCollection collection,
            Optional<WorkbenchDeliveryCollection> existing) {
        if (existing.isPresent()) {
            collectionRepository.update(collection);
        } else {
            collectionRepository.insert(collection);
        }
    }

    private void scheduleRetry(
            String runId, String contractId, String errorCode,
            Optional<WorkbenchDeliveryCollection> existing, Instant now) {
        int attempt = existing.map(WorkbenchDeliveryCollection::getAttemptCount)
                .orElse(0) + 1;
        WorkbenchDeliveryCollection retry = WorkbenchDeliveryCollection.retryPending(
                runId, contractId, errorCode, attempt,
                now.plus(RETRY_BACKOFF), now);
        persistTerminal(retry, existing);
    }

    StageDeliveryContract loadDeliveryContract(
            Workbench workbench, WorkbenchStageRunSnapshot runSnapshot) {
        WorkbenchStageSnapshot stageSnapshot = workbench
                .stage(runSnapshot.getStageInstanceIdentifier())
                .getSnapshot();
        if (!stageSnapshot.getSnapshotHash().equals(
                runSnapshot.getStageSnapshotHash())) {
            throw new IllegalStateException(
                    "stage snapshot hash drift for run "
                            + runSnapshot.getRunId());
        }
        return stageSnapshot.getDeliveryContract();
    }

    private String loadAssistantContent(long messageId) {
        List<String> rows = jdbc.query(
                "SELECT content FROM chat_message WHERE id=?",
                (rs, rowNum) -> rs.getString(1), messageId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    static String stableArtifactId(
            String workbenchId, String stageInstance, String contractId) {
        return "art-" + CanonicalHashing.sha256(
                workbenchId + ":" + stageInstance + ":" + contractId)
                .substring(0, 24);
    }
}
