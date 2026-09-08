package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.app.workbench.WorkbenchNotFoundException;
import com.example.agentweb.config.workbench.WorkbenchDeliveryProperties;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.Workbench;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.WorkbenchRepository;
import com.example.agentweb.domain.workbench.delivery.ManagedArtifactContentHash;
import com.example.agentweb.domain.workbench.delivery.RequirementReadinessPolicy;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidateRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryRevisionReceipt;
import com.example.agentweb.domain.workbench.delivery.WorkbenchDeliveryRevisionReceiptRepository;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Owner 修订托管候选：新 DRAFT、保留来源、幂等与就绪重检。
 *
 * @author alex
 * @since 2026-09-08
 */
@Service
public class WorkbenchDeliveryRevisionAppService {

    private static final String MARKDOWN_TEMPLATE = "managed-markdown@1";

    private final WorkbenchDeliveryProperties deliveryProperties;
    private final WorkbenchRepository workbenchRepository;
    private final WorkbenchContextCandidateRepository candidateRepository;
    private final WorkbenchDeliveryRevisionReceiptRepository receiptRepository;
    private final RequirementsDocumentParser requirementsParser;
    private final Clock clock;

    public WorkbenchDeliveryRevisionAppService(
            WorkbenchDeliveryProperties deliveryProperties,
            WorkbenchRepository workbenchRepository,
            WorkbenchContextCandidateRepository candidateRepository,
            WorkbenchDeliveryRevisionReceiptRepository receiptRepository,
            RequirementsDocumentParser requirementsParser,
            Clock clock) {
        this.deliveryProperties = Objects.requireNonNull(
                deliveryProperties, "deliveryProperties");
        this.workbenchRepository = Objects.requireNonNull(
                workbenchRepository, "workbenchRepository");
        this.candidateRepository = Objects.requireNonNull(
                candidateRepository, "candidateRepository");
        this.receiptRepository = Objects.requireNonNull(
                receiptRepository, "receiptRepository");
        this.requirementsParser = Objects.requireNonNull(
                requirementsParser, "requirementsParser");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional(rollbackFor = Exception.class)
    public WorkbenchContextCandidate revise(
            OwnerReference actor, ReviseDeliveryCandidateCommand command) {
        requireDeliveryEnabled();
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        Workbench workbench = workbenchRepository.findById(command.workbenchId())
                .orElseThrow(WorkbenchNotFoundException::new);
        workbench.requireOwnedBy(actor);

        Optional<WorkbenchDeliveryRevisionReceipt> replay = receiptRepository
                .findByIdempotencyKey(command.workbenchId(), command.idempotencyKey());
        if (replay.isPresent()) {
            WorkbenchDeliveryRevisionReceipt existing = replay.get();
            if (!existing.matchesReplay(
                    command.idempotencyKey(), command.requestFingerprint())) {
                throw new WorkbenchDomainException(
                        WorkbenchErrorCode.IDEMPOTENCY_CONFLICT,
                        "delivery revision idempotency key fingerprint conflict");
            }
            return candidateRepository.findById(existing.getNewCandidateId())
                    .orElseThrow(WorkbenchDomainException::runBindingCorrupted);
        }

        WorkbenchContextCandidate source = candidateRepository
                .findById(command.sourceCandidateId())
                .orElseThrow(() -> new WorkbenchDomainException(
                        WorkbenchErrorCode.WORKBENCH_DELIVERY_NOT_FOUND,
                        "delivery candidate not found"));
        source.requireOwnedBy(command.workbenchId());
        source.requireExactVersion(command.expectedCandidateVersion());

        String title = command.title() == null || command.title().isBlank()
                ? source.getTitle()
                : command.title().trim();
        String summary = command.summary() == null
                ? source.getSummary()
                : command.summary().trim();
        String canonicalJson = command.canonicalJson().trim();
        requireRequirementsReady(source.getContractId(), canonicalJson);

        Instant now = clock.instant();
        String newCandidateId = "cand-" + UUID.randomUUID();
        String markdown = "# " + title + "\n\n```json\n" + canonicalJson + "\n```\n";
        WorkbenchContextCandidate revised = source.reviseAsDraft(
                newCandidateId, title, summary, canonicalJson, markdown, now);
        candidateRepository.insert(revised);
        receiptRepository.insert(WorkbenchDeliveryRevisionReceipt.create(
                command.workbenchId(),
                command.idempotencyKey(),
                command.sourceCandidateId(),
                command.requestFingerprint(),
                revised.getCandidateId(),
                now));
        return revised;
    }

    private void requireRequirementsReady(String contractId, String canonicalJson) {
        if (!StageDeliveryContract.REQUIREMENTS_V1.equals(contractId)) {
            return;
        }
        RequirementReadinessPolicy.RequirementsDocument document =
                requirementsParser.parse(canonicalJson);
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

    private void requireDeliveryEnabled() {
        if (!deliveryProperties.isEnabled()) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.DELIVERY_DISABLED,
                    "workbench delivery is disabled");
        }
    }

    /**
     * 修订候选命令。
     */
    public record ReviseDeliveryCandidateCommand(
            WorkbenchId workbenchId,
            String sourceCandidateId,
            long expectedCandidateVersion,
            String canonicalJson,
            String title,
            String summary,
            String idempotencyKey,
            String requestFingerprint) {

        public static String fingerprintOf(
                String sourceCandidateId, long expectedVersion,
                String contractId, String canonicalJson) {
            String contentHash = ManagedArtifactContentHash.of(
                    contractId, canonicalJson);
            StringBuilder canonical = new StringBuilder();
            CanonicalHashing.appendFramed(canonical, "schema",
                    "workbench-delivery-revision@1");
            CanonicalHashing.appendFramed(
                    canonical, "sourceCandidateId", sourceCandidateId);
            CanonicalHashing.appendFramed(
                    canonical, "expectedVersion", expectedVersion);
            CanonicalHashing.appendFramed(canonical, "contentHash", contentHash);
            return CanonicalHashing.sha256(canonical.toString());
        }
    }
}
