package com.example.agentweb.domain.orchestration;

import java.util.List;
import java.util.Optional;

/**
 * Write-side domain repository for {@link OrchestrationPlan} aggregates.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public interface OrchestrationPlanRepository {

    /**
     * Inserts a new orchestration plan aggregate.
     *
     * @param plan new plan
     */
    void save(OrchestrationPlan plan);

    /**
     * Updates an existing orchestration plan using optimistic locking.
     *
     * @param plan mutated plan
     */
    void update(OrchestrationPlan plan);

    /**
     * Finds the orchestration plan associated with a parent {@code ChatRun}.
     *
     * @param parentRunId parent ChatRun ID
     * @return matching plan if present
     */
    Optional<OrchestrationPlan> findByParentRunId(String parentRunId);

    /**
     * Finds an orchestration plan by its independent primary key {@code id}.
     *
     * @param id plan ID
     * @return matching plan if present
     */
    default Optional<OrchestrationPlan> findById(String id) {
        throw new UnsupportedOperationException("findById not implemented");
    }

    /**
     * Finds a plan by owner user ID and client idempotency key.
     *
     * @param ownerUserId     owning user ID
     * @param clientRequestId idempotency key
     * @return matching plan if present
     */
    default Optional<OrchestrationPlan> findByOwnerAndClientRequestId(String ownerUserId, String clientRequestId) {
        throw new UnsupportedOperationException("findByOwnerAndClientRequestId not implemented");
    }

    /**
     * Lists non-terminal {@code STATE_MACHINE} plans for startup recovery reconciliation.
     *
     * @return active state-machine plans
     */
    default List<OrchestrationPlan> findNonTerminalStateMachinePlans() {
        throw new UnsupportedOperationException("findNonTerminalStateMachinePlans not implemented");
    }
}
