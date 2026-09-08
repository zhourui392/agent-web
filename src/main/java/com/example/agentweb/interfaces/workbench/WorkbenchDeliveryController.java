package com.example.agentweb.interfaces.workbench;

import com.example.agentweb.app.workbench.WorkbenchWriteGate;
import com.example.agentweb.app.workbench.delivery.WorkbenchDeliveryQueryAppService;
import com.example.agentweb.app.workbench.delivery.WorkbenchDeliveryRevisionAppService;
import com.example.agentweb.app.workbench.delivery.WorkbenchDeliveryRevisionAppService.ReviseDeliveryCandidateCommand;
import com.example.agentweb.app.workbench.handoff.WorkbenchDeliveryHandoffAppService;
import com.example.agentweb.app.workbench.handoff.WorkbenchDeliveryHandoffAppService.ConfirmDeliveryHandoffCommand;
import com.example.agentweb.app.workbench.handoff.WorkbenchDeliveryHandoffAppService.WorkbenchDeliveryHandoffResult;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.RunMode;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRevision;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoff;
import com.example.agentweb.interfaces.workbench.dto.ConfirmHandoffRequest;
import com.example.agentweb.interfaces.workbench.dto.DeliveryCandidateResponse;
import com.example.agentweb.interfaces.workbench.dto.DeliveryHandoffResponse;
import com.example.agentweb.interfaces.workbench.dto.DeliveryRevisionResponse;
import com.example.agentweb.interfaces.workbench.dto.ReviseDeliveryCandidateRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Workbench 托管交付与交接 Owner API。
 *
 * @author alex
 * @since 2026-09-08
 */
@RestController
@RequestMapping(path = "/api/workbenches/{workbenchId}",
        produces = MediaType.APPLICATION_JSON_VALUE)
public class WorkbenchDeliveryController {

    private final WorkbenchDeliveryQueryAppService queryAppService;
    private final WorkbenchDeliveryRevisionAppService revisionAppService;
    private final WorkbenchDeliveryHandoffAppService handoffAppService;
    private final CurrentUserProvider currentUserProvider;
    private final WorkbenchWriteGate writeGate;

    public WorkbenchDeliveryController(
            WorkbenchDeliveryQueryAppService queryAppService,
            WorkbenchDeliveryRevisionAppService revisionAppService,
            WorkbenchDeliveryHandoffAppService handoffAppService,
            CurrentUserProvider currentUserProvider,
            WorkbenchWriteGate writeGate) {
        this.queryAppService = queryAppService;
        this.revisionAppService = revisionAppService;
        this.handoffAppService = handoffAppService;
        this.currentUserProvider = currentUserProvider;
        this.writeGate = writeGate;
    }

    @GetMapping("/stages/{stageId}/deliveries")
    public Map<String, Object> listDeliveries(
            @PathVariable("workbenchId") String workbenchId,
            @PathVariable("stageId") String stageId,
            @RequestParam(value = "limit", defaultValue = "20") int limit) {
        OwnerReference actor = actor();
        WorkbenchId id = WorkbenchId.of(workbenchId);
        List<DeliveryCandidateResponse> items = queryAppService
                .listStageDeliveries(actor, id, stageId, limit)
                .stream()
                .map(DeliveryCandidateResponse::from)
                .collect(Collectors.toList());
        Map<String, Object> body = new HashMap<String, Object>(4);
        body.put("items", items);
        body.put("nextCursor", null);
        body.put("contextVersion", Long.valueOf(
                queryAppService.contextVersion(actor, id)));
        return body;
    }

    @GetMapping("/deliveries/{candidateId}")
    public DeliveryCandidateResponse getDelivery(
            @PathVariable("workbenchId") String workbenchId,
            @PathVariable("candidateId") String candidateId) {
        WorkbenchContextCandidate candidate = queryAppService
                .findCandidate(actor(), WorkbenchId.of(workbenchId), candidateId)
                .orElseThrow(() -> new WorkbenchDomainException(
                        WorkbenchErrorCode.WORKBENCH_DELIVERY_NOT_FOUND,
                        "delivery candidate not found"));
        return DeliveryCandidateResponse.from(candidate);
    }

    @PostMapping("/deliveries/{candidateId}/revisions")
    public DeliveryCandidateResponse reviseDelivery(
            @PathVariable("workbenchId") String workbenchId,
            @PathVariable("candidateId") String candidateId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody ReviseDeliveryCandidateRequest request) {
        writeGate.requireWritable();
        OwnerReference actor = actor();
        WorkbenchId id = WorkbenchId.of(workbenchId);
        WorkbenchContextCandidate source = queryAppService
                .findCandidate(actor, id, candidateId)
                .orElseThrow(() -> new WorkbenchDomainException(
                        WorkbenchErrorCode.WORKBENCH_DELIVERY_NOT_FOUND,
                        "delivery candidate not found"));
        long expectedVersion = parseCandidateIfMatch(ifMatch);
        String fingerprint = ReviseDeliveryCandidateCommand.fingerprintOf(
                candidateId,
                expectedVersion,
                source.getContractId(),
                request.getCanonicalJson());
        WorkbenchContextCandidate revised = revisionAppService.revise(
                actor,
                new ReviseDeliveryCandidateCommand(
                        id,
                        candidateId,
                        expectedVersion,
                        request.getCanonicalJson(),
                        request.getTitle(),
                        request.getSummary(),
                        idempotencyKey,
                        fingerprint));
        return DeliveryCandidateResponse.from(revised);
    }

    @PostMapping("/handoffs")
    public ResponseEntity<DeliveryHandoffResponse> createHandoff(
            @PathVariable("workbenchId") String workbenchId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody ConfirmHandoffRequest request) {
        writeGate.requireWritable();
        OwnerReference actor = actor();
        WorkbenchId id = WorkbenchId.of(workbenchId);
        WorkbenchContextCandidate candidate = queryAppService
                .findCandidate(actor, id, request.getCandidateId())
                .orElseThrow(() -> new WorkbenchDomainException(
                        WorkbenchErrorCode.WORKBENCH_DELIVERY_NOT_FOUND,
                        "delivery candidate not found"));
        long expectedWorkbenchVersion = parseIfMatch(ifMatch);
        RunMode runMode = request.getRunMode() == null || request.getRunMode().isBlank()
                ? null
                : RunMode.valueOf(request.getRunMode().trim().toUpperCase(Locale.ROOT));
        String fingerprint = ConfirmDeliveryHandoffCommand.fingerprintOf(
                request.getCandidateId(),
                request.getCandidateVersion(),
                candidate.getContentHash(),
                request.getTargetStageInstanceIdentifier(),
                request.getTargetConversationGeneration(),
                request.getExpectedContextVersion(),
                expectedWorkbenchVersion,
                runMode);
        ConfirmDeliveryHandoffCommand command = new ConfirmDeliveryHandoffCommand(
                id,
                request.getCandidateId(),
                request.getCandidateVersion(),
                request.getExpectedContextVersion(),
                expectedWorkbenchVersion,
                request.getTargetStageInstanceIdentifier(),
                request.getTargetConversationGeneration(),
                runMode,
                idempotencyKey,
                fingerprint);
        WorkbenchDeliveryHandoffResult result =
                handoffAppService.confirmAndHandoff(actor, command);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(DeliveryHandoffResponse.from(result));
    }

    @GetMapping("/handoffs/{handoffId}")
    public DeliveryHandoffResponse getHandoff(
            @PathVariable("workbenchId") String workbenchId,
            @PathVariable("handoffId") String handoffId) {
        WorkbenchDeliveryHandoff handoff = handoffAppService
                .findHandoff(actor(), WorkbenchId.of(workbenchId), handoffId)
                .orElseThrow(() -> new WorkbenchDomainException(
                        WorkbenchErrorCode.WORKBENCH_DELIVERY_NOT_FOUND,
                        "handoff not found"));
        return DeliveryHandoffResponse.fromHandoff(handoff, false);
    }

    @GetMapping("/artifacts/{artifactId}/revisions/{revision}")
    public DeliveryRevisionResponse getRevision(
            @PathVariable("workbenchId") String workbenchId,
            @PathVariable("artifactId") String artifactId,
            @PathVariable("revision") long revision) {
        WorkbenchContextRevision found = queryAppService
                .findRevision(actor(), WorkbenchId.of(workbenchId),
                        artifactId, revision)
                .orElseThrow(() -> new WorkbenchDomainException(
                        WorkbenchErrorCode.WORKBENCH_DELIVERY_NOT_FOUND,
                        "artifact revision not found"));
        return DeliveryRevisionResponse.from(found);
    }

    private OwnerReference actor() {
        return OwnerReference.of(
                currentUserProvider.currentUserId(),
                currentUserProvider.currentUserName());
    }

    private static long parseIfMatch(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.REQUEST_INVALID,
                    "If-Match workbench version is required");
        }
        try {
            return Long.parseLong(ifMatch.trim());
        } catch (NumberFormatException ex) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.REQUEST_INVALID,
                    "If-Match workbench version is invalid");
        }
    }

    private static long parseCandidateIfMatch(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.REQUEST_INVALID,
                    "If-Match candidate version is required");
        }
        try {
            long version = Long.parseLong(ifMatch.trim());
            if (version < 0L) {
                throw new WorkbenchDomainException(
                        WorkbenchErrorCode.REQUEST_INVALID,
                        "If-Match candidate version is invalid");
            }
            return version;
        } catch (NumberFormatException ex) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.REQUEST_INVALID,
                    "If-Match candidate version is invalid");
        }
    }
}
