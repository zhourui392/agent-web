package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.app.workbench.WorkbenchNotFoundException;
import com.example.agentweb.config.workbench.WorkbenchDeliveryProperties;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.Workbench;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.WorkbenchRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContext;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidateRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRepository;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRevision;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRevisionRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Owner 侧托管交付读模型。
 *
 * @author alex
 * @since 2026-09-08
 */
@Service
public class WorkbenchDeliveryQueryAppService {

    private final WorkbenchDeliveryProperties deliveryProperties;
    private final WorkbenchRepository workbenchRepository;
    private final WorkbenchContextRepository contextRepository;
    private final WorkbenchContextCandidateRepository candidateRepository;
    private final WorkbenchContextRevisionRepository revisionRepository;

    public WorkbenchDeliveryQueryAppService(
            WorkbenchDeliveryProperties deliveryProperties,
            WorkbenchRepository workbenchRepository,
            WorkbenchContextRepository contextRepository,
            WorkbenchContextCandidateRepository candidateRepository,
            WorkbenchContextRevisionRepository revisionRepository) {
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
    }

    public List<WorkbenchContextCandidate> listStageDeliveries(
            OwnerReference actor, WorkbenchId workbenchId,
            String stageInstanceIdentifier, int limit) {
        requireEnabled();
        requireOwned(actor, workbenchId).stage(stageInstanceIdentifier);
        int bounded = Math.min(Math.max(limit, 1), 100);
        return candidateRepository.listByStage(
                workbenchId, stageInstanceIdentifier, bounded);
    }

    /**
     * Owner 可见的当前 ContextVersion；无目录行时为 0。
     */
    public long contextVersion(OwnerReference actor, WorkbenchId workbenchId) {
        requireEnabled();
        requireOwned(actor, workbenchId);
        return contextRepository.findByWorkbenchId(workbenchId)
                .map(WorkbenchContext::getVersion)
                .orElse(0L);
    }

    public Optional<WorkbenchContextCandidate> findCandidate(
            OwnerReference actor, WorkbenchId workbenchId, String candidateId) {
        requireEnabled();
        requireOwned(actor, workbenchId);
        Optional<WorkbenchContextCandidate> candidate =
                candidateRepository.findById(candidateId);
        if (candidate.isEmpty()
                || !candidate.get().getWorkbenchId().equals(workbenchId)) {
            return Optional.empty();
        }
        return candidate;
    }

    public Optional<WorkbenchContextRevision> findRevision(
            OwnerReference actor, WorkbenchId workbenchId,
            String artifactId, long revision) {
        requireEnabled();
        requireOwned(actor, workbenchId);
        return revisionRepository.find(workbenchId, artifactId, revision);
    }

    private Workbench requireOwned(OwnerReference actor, WorkbenchId workbenchId) {
        Workbench workbench = workbenchRepository.findById(workbenchId)
                .orElseThrow(WorkbenchNotFoundException::new);
        workbench.requireOwnedBy(actor);
        return workbench;
    }

    private void requireEnabled() {
        if (!deliveryProperties.isEnabled()) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.DELIVERY_DISABLED,
                    "workbench delivery is disabled");
        }
    }
}
