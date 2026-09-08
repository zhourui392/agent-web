package com.example.agentweb.domain.workbench.handoff;

import com.example.agentweb.domain.workbench.WorkbenchId;

import java.util.Optional;

/**
 * 成果交接写侧仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
public interface WorkbenchDeliveryHandoffRepository {

    void insert(WorkbenchDeliveryHandoff handoff);

    void update(WorkbenchDeliveryHandoff handoff, long expectedVersion);

    Optional<WorkbenchDeliveryHandoff> findById(String handoffId);

    Optional<WorkbenchDeliveryHandoff> findByIdempotencyKey(
            WorkbenchId workbenchId, String idempotencyKey);

    Optional<WorkbenchDeliveryHandoff> findByTargetGeneration(
            WorkbenchId workbenchId,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration);

    Optional<WorkbenchDeliveryHandoff> findByTargetRunId(String targetRunId);
}
