package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.workbench.WorkbenchId;

import java.util.Optional;

/**
 * 候选修订幂等回执写侧仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
public interface WorkbenchDeliveryRevisionReceiptRepository {

    void insert(WorkbenchDeliveryRevisionReceipt receipt);

    Optional<WorkbenchDeliveryRevisionReceipt> findByIdempotencyKey(
            WorkbenchId workbenchId, String idempotencyKey);
}
