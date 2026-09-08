package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.shared.DomainText;
import com.example.agentweb.domain.workbench.WorkbenchId;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * 候选修订幂等回执。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class WorkbenchDeliveryRevisionReceipt {

    private final WorkbenchId workbenchId;
    private final String idempotencyKey;
    private final String sourceCandidateId;
    private final String requestFingerprint;
    private final String newCandidateId;
    private final Instant createdAt;

    private WorkbenchDeliveryRevisionReceipt(
            WorkbenchId workbenchId, String idempotencyKey,
            String sourceCandidateId, String requestFingerprint,
            String newCandidateId, Instant createdAt) {
        this.workbenchId = Objects.requireNonNull(workbenchId, "workbench id");
        this.idempotencyKey = DomainText.require(
                idempotencyKey, "revision idempotency key", 128);
        this.sourceCandidateId = DomainText.require(
                sourceCandidateId, "source candidate id", 128);
        this.requestFingerprint = DomainText.requireSha256(
                requestFingerprint, "revision request fingerprint");
        this.newCandidateId = DomainText.require(
                newCandidateId, "new candidate id", 128);
        this.createdAt = DomainText.requireTime(createdAt, "created at");
    }

    public static WorkbenchDeliveryRevisionReceipt create(
            WorkbenchId workbenchId, String idempotencyKey,
            String sourceCandidateId, String requestFingerprint,
            String newCandidateId, Instant createdAt) {
        return new WorkbenchDeliveryRevisionReceipt(
                workbenchId, idempotencyKey, sourceCandidateId,
                requestFingerprint, newCandidateId, createdAt);
    }

    public static WorkbenchDeliveryRevisionReceipt restore(
            WorkbenchId workbenchId, String idempotencyKey,
            String sourceCandidateId, String requestFingerprint,
            String newCandidateId, Instant createdAt) {
        return new WorkbenchDeliveryRevisionReceipt(
                workbenchId, idempotencyKey, sourceCandidateId,
                requestFingerprint, newCandidateId, createdAt);
    }

    public boolean matchesReplay(String idempotencyKey, String requestFingerprint) {
        return this.idempotencyKey.equals(idempotencyKey)
                && this.requestFingerprint.equals(requestFingerprint);
    }
}
