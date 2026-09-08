package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.shared.DomainText;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * Run 终态交付收集回执。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class WorkbenchDeliveryCollection {

    private final String runId;
    private final String contractId;
    private final DeliveryCollectionStatus status;
    private final String candidateId;
    private final String errorCode;
    private final int attemptCount;
    private final Instant nextRetryAt;
    private final Instant updatedAt;

    private WorkbenchDeliveryCollection(
            String runId, String contractId, DeliveryCollectionStatus status,
            String candidateId, String errorCode, int attemptCount,
            Instant nextRetryAt, Instant updatedAt) {
        this.runId = DomainText.require(runId, "run id", 128);
        this.contractId = contractId == null
                ? null
                : DomainText.require(contractId, "contract id", 64);
        this.status = Objects.requireNonNull(status, "collection status");
        this.candidateId = candidateId == null
                ? null
                : DomainText.require(candidateId, "candidate id", 128);
        this.errorCode = errorCode;
        if (attemptCount < 0) {
            throw new IllegalArgumentException("attempt count must not be negative");
        }
        this.attemptCount = attemptCount;
        this.nextRetryAt = nextRetryAt;
        this.updatedAt = DomainText.requireTime(updatedAt, "updated at");
    }

    public static WorkbenchDeliveryCollection done(
            String runId, String contractId, String candidateId,
            int attemptCount, Instant updatedAt) {
        return new WorkbenchDeliveryCollection(
                runId, contractId, DeliveryCollectionStatus.DONE,
                candidateId, null, attemptCount, null, updatedAt);
    }

    public static WorkbenchDeliveryCollection invalid(
            String runId, String contractId, String errorCode,
            int attemptCount, Instant updatedAt) {
        return new WorkbenchDeliveryCollection(
                runId, contractId, DeliveryCollectionStatus.INVALID,
                null, errorCode, attemptCount, null, updatedAt);
    }

    public static WorkbenchDeliveryCollection retryPending(
            String runId, String contractId, String errorCode,
            int attemptCount, Instant nextRetryAt, Instant updatedAt) {
        return new WorkbenchDeliveryCollection(
                runId, contractId, DeliveryCollectionStatus.RETRY_PENDING,
                null, errorCode, attemptCount, nextRetryAt, updatedAt);
    }

    public static WorkbenchDeliveryCollection restore(
            String runId, String contractId, DeliveryCollectionStatus status,
            String candidateId, String errorCode, int attemptCount,
            Instant nextRetryAt, Instant updatedAt) {
        return new WorkbenchDeliveryCollection(
                runId, contractId, status, candidateId, errorCode,
                attemptCount, nextRetryAt, updatedAt);
    }
}
