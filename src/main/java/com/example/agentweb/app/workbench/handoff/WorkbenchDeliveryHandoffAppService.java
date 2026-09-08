package com.example.agentweb.app.workbench.handoff;

import com.example.agentweb.app.workbench.WorkbenchNotFoundException;
import com.example.agentweb.app.workbench.delivery.PendingStageRunInput;
import com.example.agentweb.app.workbench.delivery.RequirementsDocumentParser;
import com.example.agentweb.app.workbench.run.PreparedWorkbenchStageRun;
import com.example.agentweb.app.workbench.run.SubmitWorkbenchStageRunCommand;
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
import com.example.agentweb.domain.workbench.delivery.BoundStageInputContent;
import com.example.agentweb.domain.workbench.delivery.RequirementReadinessPolicy;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContext;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidateRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidateStatus;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRevision;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRevisionRepository;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoff;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoffRepository;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import com.example.agentweb.domain.workbench.stage.StageExecutionDefaults;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageState;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Owner 确认候选并交接启动目标阶段 Run 的应用编排。
 *
 * @author alex
 * @since 2026-09-08
 */
@Service
public class WorkbenchDeliveryHandoffAppService {

    private final WorkbenchDeliveryProperties deliveryProperties;
    private final WorkbenchRepository workbenchRepository;
    private final WorkbenchContextRepository contextRepository;
    private final WorkbenchContextCandidateRepository candidateRepository;
    private final WorkbenchContextRevisionRepository revisionRepository;
    private final WorkbenchDeliveryHandoffRepository handoffRepository;
    private final WorkbenchStageRunPreparationService preparationService;
    private final WorkbenchStageRunSubmissionCommitter submissionCommitter;
    private final RequirementsDocumentParser requirementsParser;
    private final Clock clock;

    public WorkbenchDeliveryHandoffAppService(
            WorkbenchDeliveryProperties deliveryProperties,
            WorkbenchRepository workbenchRepository,
            WorkbenchContextRepository contextRepository,
            WorkbenchContextCandidateRepository candidateRepository,
            WorkbenchContextRevisionRepository revisionRepository,
            WorkbenchDeliveryHandoffRepository handoffRepository,
            WorkbenchStageRunPreparationService preparationService,
            WorkbenchStageRunSubmissionCommitter submissionCommitter,
            RequirementsDocumentParser requirementsParser,
            Clock clock) {
        this.deliveryProperties = Objects.requireNonNull(
                deliveryProperties, "deliveryProperties");
        this.workbenchRepository = Objects.requireNonNull(
                workbenchRepository, "workbenchRepository");
        this.contextRepository = Objects.requireNonNull(
                contextRepository, "contextRepository");
        this.candidateRepository = Objects.requireNonNull(
                candidateRepository, "candidateRepository");
        this.revisionRepository = Objects.requireNonNull(
                revisionRepository, "revisionRepository");
        this.handoffRepository = Objects.requireNonNull(
                handoffRepository, "handoffRepository");
        this.preparationService = Objects.requireNonNull(
                preparationService, "preparationService");
        this.submissionCommitter = Objects.requireNonNull(
                submissionCommitter, "submissionCommitter");
        this.requirementsParser = Objects.requireNonNull(
                requirementsParser, "requirementsParser");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public WorkbenchDeliveryHandoffResult confirmAndHandoff(
            OwnerReference actor, ConfirmDeliveryHandoffCommand command) {
        requireDeliveryEnabled();
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        Workbench workbench = workbenchRepository.findById(command.workbenchId())
                .orElseThrow(WorkbenchNotFoundException::new);
        workbench.requireOwnedBy(actor);

        Optional<WorkbenchDeliveryHandoff> replay = handoffRepository
                .findByIdempotencyKey(command.workbenchId(), command.idempotencyKey());
        if (replay.isPresent()) {
            WorkbenchDeliveryHandoff existing = replay.get();
            if (!existing.matchesReplay(
                    command.idempotencyKey(), command.requestFingerprint())) {
                throw new WorkbenchDomainException(
                        WorkbenchErrorCode.WORKBENCH_HANDOFF_IDEMPOTENCY_CONFLICT,
                        "handoff idempotency key fingerprint conflict");
            }
            return WorkbenchDeliveryHandoffResult.replayed(existing, workbench);
        }

        Optional<WorkbenchDeliveryHandoff> alreadyBound = handoffRepository
                .findByTargetGeneration(
                        command.workbenchId(),
                        command.targetStageInstanceIdentifier(),
                        command.targetConversationGeneration());
        if (alreadyBound.isPresent()) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.STAGE_HANDOFF_ALREADY_BOUND,
                    "target stage generation already has a handoff");
        }

        WorkbenchContextCandidate candidate = candidateRepository
                .findById(command.candidateId())
                .orElseThrow(() -> new WorkbenchDomainException(
                        WorkbenchErrorCode.WORKBENCH_DELIVERY_NOT_FOUND,
                        "delivery candidate not found"));
        candidate.requireOwnedBy(command.workbenchId());
        candidate.requireExactVersion(command.candidateVersion());
        if (candidate.getStatus() != WorkbenchContextCandidateStatus.DRAFT
                && candidate.getStatus() != WorkbenchContextCandidateStatus.PUBLISHED) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.REQUEST_INVALID,
                    "candidate is not available for handoff");
        }
        requireRequirementsReady(candidate);

        WorkbenchStageState targetStage =
                workbench.stage(command.targetStageInstanceIdentifier());
        StageDeliveryContract targetContract =
                targetStage.getSnapshot().getDeliveryContract();
        if (targetContract == null || !targetContract.requiresInput()) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.REQUEST_INVALID,
                    "target stage does not require delivery input");
        }
        RunMode runMode = resolveRunMode(command.runMode(), targetStage);
        StageExecutionDefaults executionDefaults =
                targetStage.getSnapshot().getExecutionDefaults();

        WorkbenchContext context = contextRepository
                .findByWorkbenchId(command.workbenchId())
                .orElseGet(() -> {
                    WorkbenchContext created = WorkbenchContext.createEmpty(
                            command.workbenchId());
                    contextRepository.insert(created);
                    return created;
                });
        context.requireExactVersion(command.expectedContextVersion());

        long nextRevision = candidateRepository
                .findMaxRevision(command.workbenchId(), candidate.getArtifactId())
                .orElse(0L) + 1L;
        if (candidate.getStatus() == WorkbenchContextCandidateStatus.PUBLISHED) {
            nextRevision = candidateRepository
                    .findMaxRevision(command.workbenchId(), candidate.getArtifactId())
                    .orElseThrow(() -> new WorkbenchDomainException(
                            WorkbenchErrorCode.RUN_BINDING_CORRUPTED,
                            "published candidate missing revision"));
        }
        final long artifactRevision = nextRevision;

        BoundStageInputContent boundContent = BoundStageInputContent.of(
                candidate.getArtifactId(), artifactRevision, candidate.getContentHash(),
                candidate.getContractId(), candidate.getTitle(),
                candidate.getCanonicalJson(), candidate.getMarkdownProjection());
        String handoffId = "handoff-" + UUID.randomUUID();
        PendingStageRunInput pending = new PendingStageRunInput(
                boundContent, command.targetStageInstanceIdentifier(),
                command.targetConversationGeneration(), handoffId);

        SubmitWorkbenchStageRunCommand runCommand =
                new SubmitWorkbenchStageRunCommand(
                        command.workbenchId(),
                        command.targetStageInstanceIdentifier(),
                        command.expectedWorkbenchVersion(),
                        command.idempotencyKey() + ":run",
                        "Continue from confirmed delivery "
                                + candidate.getArtifactId()
                                + "@" + artifactRevision,
                        runMode,
                        Collections.emptyList(),
                        executionDefaults == null
                                ? null : executionDefaults.getProfileId(),
                        executionDefaults == null
                                ? null : executionDefaults.getModel(),
                        executionDefaults == null
                                ? null : executionDefaults.getReasoningEffort());
        PreparedWorkbenchStageRun prepared = preparationService.prepare(
                actor, runCommand, pending);

        Instant now = clock.instant();
        long expectedContextVersion = command.expectedContextVersion();
        boolean publishNew = candidate.getStatus()
                == WorkbenchContextCandidateStatus.DRAFT;
        long candidateExpectedVersion = candidate.getVersion();
        java.util.concurrent.atomic.AtomicReference<WorkbenchContextRevision>
                publishedRevision =
                new java.util.concurrent.atomic.AtomicReference<WorkbenchContextRevision>();

        WorkbenchStageRunSubmissionResult submission =
                submissionCommitter.commit(actor, prepared, () -> {
                    WorkbenchContextRevision revision;
                    if (publishNew) {
                        WorkbenchContext loaded = contextRepository
                                .findByWorkbenchId(command.workbenchId())
                                .orElseThrow(WorkbenchDomainException::runBindingCorrupted);
                        long before = loaded.getVersion();
                        loaded.requireExactVersion(expectedContextVersion);
                        WorkbenchContextCandidate fresh = candidateRepository
                                .findById(command.candidateId())
                                .orElseThrow(() -> new WorkbenchDomainException(
                                        WorkbenchErrorCode.WORKBENCH_DELIVERY_NOT_FOUND,
                                        "delivery candidate not found"));
                        fresh.requireExactVersion(candidateExpectedVersion);
                        revision = loaded.publishManagedRevision(
                                fresh, artifactRevision, actor, now,
                                expectedContextVersion);
                        contextRepository.update(loaded, before);
                        candidateRepository.update(fresh, candidateExpectedVersion);
                        revisionRepository.insert(revision);
                    } else {
                        revision = revisionRepository.find(
                                        command.workbenchId(),
                                        candidate.getArtifactId(), artifactRevision)
                                .orElseThrow(WorkbenchDomainException
                                        ::runBindingCorrupted);
                    }
                    publishedRevision.set(revision);
                }, runId -> {
                    WorkbenchContextRevision revision = publishedRevision.get();
                    if (revision == null) {
                        throw WorkbenchDomainException.runBindingCorrupted();
                    }
                    WorkbenchDeliveryHandoff handoff =
                            WorkbenchDeliveryHandoff.submit(
                                    handoffId, command.workbenchId(),
                                    revision.getArtifactId(),
                                    revision.getRevision(),
                                    revision.getContentHash(),
                                    command.targetStageInstanceIdentifier(),
                                    command.targetConversationGeneration(),
                                    command.requestFingerprint(),
                                    command.idempotencyKey(),
                                    runId,
                                    actor, now);
                    handoffRepository.insert(handoff);
                });

        WorkbenchDeliveryHandoff saved = handoffRepository.findById(handoffId)
                .orElseThrow(WorkbenchDomainException::runBindingCorrupted);
        return WorkbenchDeliveryHandoffResult.created(
                saved, submission.getWorkbenchVersion());
    }

    public Optional<WorkbenchDeliveryHandoff> findHandoff(
            OwnerReference actor, WorkbenchId workbenchId, String handoffId) {
        requireDeliveryEnabled();
        Workbench workbench = workbenchRepository.findById(workbenchId)
                .orElseThrow(WorkbenchNotFoundException::new);
        workbench.requireOwnedBy(actor);
        Optional<WorkbenchDeliveryHandoff> handoff =
                handoffRepository.findById(handoffId);
        if (handoff.isEmpty()
                || !handoff.get().getWorkbenchId().equals(workbenchId)) {
            return Optional.empty();
        }
        return handoff;
    }

    private void requireDeliveryEnabled() {
        if (!deliveryProperties.isEnabled()) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.DELIVERY_DISABLED,
                    "workbench delivery is disabled");
        }
    }

    private void requireRequirementsReady(WorkbenchContextCandidate candidate) {
        if (!StageDeliveryContract.REQUIREMENTS_V1.equals(
                candidate.getContractId())) {
            return;
        }
        RequirementReadinessPolicy.RequirementsDocument document =
                requirementsParser.parse(candidate.getCanonicalJson());
        RequirementReadinessPolicy.ReadinessResult readiness =
                RequirementReadinessPolicy.evaluate(document);
        if (!readiness.ready()) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.REQUIREMENTS_NOT_READY,
                    "requirements are not ready: missing="
                            + readiness.missingFields()
                            + " blocking="
                            + readiness.blockingBusinessQuestionIds());
        }
    }

    private RunMode resolveRunMode(RunMode requested, WorkbenchStageState stage) {
        if (requested != null) {
            return requested;
        }
        StageExecutionDefaults defaults =
                stage.getSnapshot().getExecutionDefaults();
        if (defaults != null && defaults.getRunMode() != null) {
            return defaults.getRunMode();
        }
        throw new WorkbenchDomainException(
                WorkbenchErrorCode.REQUEST_INVALID,
                "runMode is required when stage has no executionDefaults");
    }

    /**
     * 交接请求命令。
     */
    public record ConfirmDeliveryHandoffCommand(
            WorkbenchId workbenchId,
            String candidateId,
            long candidateVersion,
            long expectedContextVersion,
            long expectedWorkbenchVersion,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration,
            RunMode runMode,
            String idempotencyKey,
            String requestFingerprint) {

        public static String fingerprintOf(
                String candidateId, long candidateVersion, String contentHash,
                String targetStage, long generation, long expectedContextVersion,
                long expectedWorkbenchVersion, RunMode runMode) {
            StringBuilder canonical = new StringBuilder();
            CanonicalHashing.appendFramed(canonical, "schema",
                    "workbench-delivery-handoff@1");
            CanonicalHashing.appendFramed(canonical, "candidateId", candidateId);
            CanonicalHashing.appendFramed(
                    canonical, "candidateVersion", Long.valueOf(candidateVersion));
            CanonicalHashing.appendFramed(canonical, "contentHash", contentHash);
            CanonicalHashing.appendFramed(
                    canonical, "targetStageInstanceIdentifier", targetStage);
            CanonicalHashing.appendFramed(
                    canonical, "targetConversationGeneration",
                    Long.valueOf(generation));
            CanonicalHashing.appendFramed(
                    canonical, "expectedContextVersion",
                    Long.valueOf(expectedContextVersion));
            CanonicalHashing.appendFramed(
                    canonical, "expectedWorkbenchVersion",
                    Long.valueOf(expectedWorkbenchVersion));
            CanonicalHashing.appendFramed(
                    canonical, "runMode", runMode == null ? "" : runMode.name());
            return CanonicalHashing.sha256(canonical.toString());
        }
    }

    /**
     * 交接结果。
     */
    public record WorkbenchDeliveryHandoffResult(
            WorkbenchDeliveryHandoff handoff,
            long workbenchVersion,
            boolean replayed) {

        public static WorkbenchDeliveryHandoffResult created(
                WorkbenchDeliveryHandoff handoff, long workbenchVersion) {
            return new WorkbenchDeliveryHandoffResult(
                    handoff, workbenchVersion, false);
        }

        public static WorkbenchDeliveryHandoffResult replayed(
                WorkbenchDeliveryHandoff handoff, Workbench workbench) {
            return new WorkbenchDeliveryHandoffResult(
                    handoff, workbench.getVersion(), true);
        }
    }
}
