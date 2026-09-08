package com.example.agentweb.domain.workbench.handoff;

import com.example.agentweb.domain.shared.DomainText;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.WorkbenchId;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * 把不可变成果版本绑定到目标阶段代次并提交目标 Run 的交接事实。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class WorkbenchDeliveryHandoff {

    private final String handoffId;
    private final WorkbenchId workbenchId;
    private final String artifactId;
    private final long artifactRevision;
    private final String contentHash;
    private final String targetStageInstanceIdentifier;
    private final long targetConversationGeneration;
    private final String requestFingerprint;
    private final String idempotencyKey;
    private final String targetRunId;
    private final OwnerReference confirmedBy;
    private final Instant submittedAt;
    private WorkbenchDeliveryHandoffStatus status;
    private String failureCode;
    private long version;

    private WorkbenchDeliveryHandoff(
            String handoffId, WorkbenchId workbenchId, String artifactId,
            long artifactRevision, String contentHash,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration, String requestFingerprint,
            String idempotencyKey, String targetRunId,
            OwnerReference confirmedBy, Instant submittedAt,
            WorkbenchDeliveryHandoffStatus status, String failureCode,
            long version) {
        this.handoffId = DomainText.require(handoffId, "handoff id", 128);
        this.workbenchId = Objects.requireNonNull(workbenchId, "workbench id");
        this.artifactId = DomainText.require(artifactId, "artifact id", 128);
        if (artifactRevision < 1L) {
            throw new IllegalArgumentException("artifact revision must be positive");
        }
        this.artifactRevision = artifactRevision;
        this.contentHash = DomainText.requireSha256(contentHash, "artifact content hash");
        this.targetStageInstanceIdentifier = DomainText.require(
                targetStageInstanceIdentifier, "target stage instance", 128);
        if (targetConversationGeneration < 1L) {
            throw new IllegalArgumentException(
                    "target conversation generation must be positive");
        }
        this.targetConversationGeneration = targetConversationGeneration;
        this.requestFingerprint = DomainText.requireSha256(
                requestFingerprint, "handoff request fingerprint");
        this.idempotencyKey = DomainText.require(
                idempotencyKey, "handoff idempotency key", 128);
        this.targetRunId = DomainText.require(targetRunId, "target run id", 128);
        this.confirmedBy = Objects.requireNonNull(confirmedBy, "confirmed by");
        this.submittedAt = DomainText.requireTime(submittedAt, "handoff submitted at");
        this.status = Objects.requireNonNull(status, "handoff status");
        this.failureCode = failureCode;
        if (version < 0L) {
            throw new IllegalArgumentException("handoff version must not be negative");
        }
        this.version = version;
    }

    public static WorkbenchDeliveryHandoff submit(
            String handoffId, WorkbenchId workbenchId, String artifactId,
            long artifactRevision, String contentHash,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration, String requestFingerprint,
            String idempotencyKey, String targetRunId,
            OwnerReference confirmedBy, Instant submittedAt) {
        return new WorkbenchDeliveryHandoff(
                handoffId, workbenchId, artifactId, artifactRevision, contentHash,
                targetStageInstanceIdentifier, targetConversationGeneration,
                requestFingerprint, idempotencyKey, targetRunId, confirmedBy,
                submittedAt, WorkbenchDeliveryHandoffStatus.SUBMITTED, null, 0L);
    }

    public static WorkbenchDeliveryHandoff restore(
            String handoffId, WorkbenchId workbenchId, String artifactId,
            long artifactRevision, String contentHash,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration, String requestFingerprint,
            String idempotencyKey, String targetRunId,
            OwnerReference confirmedBy, Instant submittedAt,
            WorkbenchDeliveryHandoffStatus status, String failureCode,
            long version) {
        return new WorkbenchDeliveryHandoff(
                handoffId, workbenchId, artifactId, artifactRevision, contentHash,
                targetStageInstanceIdentifier, targetConversationGeneration,
                requestFingerprint, idempotencyKey, targetRunId, confirmedBy,
                submittedAt, status, failureCode, version);
    }

    public void markRunning(String expectedTargetRunId) {
        requireSameRun(expectedTargetRunId);
        if (status == WorkbenchDeliveryHandoffStatus.RUNNING
                || status == WorkbenchDeliveryHandoffStatus.SUCCEEDED
                || status == WorkbenchDeliveryHandoffStatus.FAILED
                || status == WorkbenchDeliveryHandoffStatus.INTERRUPTED) {
            return;
        }
        if (status != WorkbenchDeliveryHandoffStatus.SUBMITTED) {
            throw new IllegalStateException("handoff cannot enter RUNNING from " + status);
        }
        status = WorkbenchDeliveryHandoffStatus.RUNNING;
        version++;
    }

    public void markTerminal(
            String expectedTargetRunId, WorkbenchDeliveryHandoffStatus terminal,
            String optionalFailureCode) {
        requireSameRun(expectedTargetRunId);
        if (terminal != WorkbenchDeliveryHandoffStatus.SUCCEEDED
                && terminal != WorkbenchDeliveryHandoffStatus.FAILED
                && terminal != WorkbenchDeliveryHandoffStatus.INTERRUPTED) {
            throw new IllegalArgumentException("terminal handoff status required");
        }
        if (status == WorkbenchDeliveryHandoffStatus.SUCCEEDED
                || status == WorkbenchDeliveryHandoffStatus.FAILED
                || status == WorkbenchDeliveryHandoffStatus.INTERRUPTED) {
            if (status != terminal) {
                throw new IllegalStateException(
                        "handoff already terminal as " + status);
            }
            return;
        }
        if (status != WorkbenchDeliveryHandoffStatus.SUBMITTED
                && status != WorkbenchDeliveryHandoffStatus.RUNNING) {
            throw new IllegalStateException(
                    "handoff cannot enter " + terminal + " from " + status);
        }
        status = terminal;
        failureCode = optionalFailureCode;
        version++;
    }

    public boolean matchesReplay(String idempotencyKey, String requestFingerprint) {
        return this.idempotencyKey.equals(idempotencyKey)
                && this.requestFingerprint.equals(requestFingerprint);
    }

    private void requireSameRun(String expectedTargetRunId) {
        if (!targetRunId.equals(DomainText.require(
                expectedTargetRunId, "expected target run id", 128))) {
            throw new IllegalArgumentException(
                    "handoff target run id does not match");
        }
    }
}
