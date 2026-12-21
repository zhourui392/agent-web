package com.example.agentweb.domain.orchestration;

import java.util.List;
import java.util.Optional;

/**
 * Write-side repository for {@link AgentDelegation} aggregates and merge audit entries.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public interface AgentDelegationRepository {

    /**
     * Inserts a new delegation aggregate.
     *
     * @param delegation new aggregate
     */
    void save(AgentDelegation delegation);

    /**
     * Finds a delegation by primary ID.
     *
     * @param id delegation ID
     * @return matching delegation if present
     */
    Optional<AgentDelegation> findById(String id);

    /**
     * Lists all delegations for a parent {@code ChatRun} ordered by sequence number.
     *
     * @param parentRunId parent run ID
     * @return delegations belonging to the parent run
     */
    List<AgentDelegation> findByParentRunId(String parentRunId);

    /**
     * Finds a delegation by parent run ID and idempotency key.
     *
     * @param parentRunId     parent run ID
     * @param clientRequestId client idempotency key
     * @return matching delegation if present
     */
    Optional<AgentDelegation> findByClientRequestId(String parentRunId, String clientRequestId);

    /**
     * Lists all delegations belonging to a {@code STATE_MACHINE} plan ordered by sequence number.
     *
     * @param planId orchestration plan ID
     * @return delegations for the plan
     */
    default List<AgentDelegation> findByPlanId(String planId) {
        throw new UnsupportedOperationException("findByPlanId not implemented");
    }

    /**
     * Finds a delegation by plan ID and client idempotency key.
     *
     * @param planId          orchestration plan ID
     * @param clientRequestId client idempotency key
     * @return matching delegation if present
     */
    default Optional<AgentDelegation> findByPlanClientRequestId(String planId, String clientRequestId) {
        throw new UnsupportedOperationException("findByPlanClientRequestId not implemented");
    }

    /**
     * Computes the next 1-based monotonic {@code sequence_no} within the given plan.
     *
     * @param planId orchestration plan ID
     * @return next sequence number
     */
    default int nextSequenceNoForPlan(String planId) {
        throw new UnsupportedOperationException("nextSequenceNoForPlan not implemented");
    }

    /**
     * Finds all non-terminal delegations across all parent runs and plans for restart recovery.
     *
     * @return active delegations
     */
    List<AgentDelegation> findAllNonTerminal();

    /**
     * Updates an existing delegation using optimistic locking on {@code version}.
     *
     * @param delegation mutated aggregate
     * @throws IllegalStateException if the stored version no longer matches
     */
    void update(AgentDelegation delegation);

    /**
     * Appends an immutable integration audit log entry.
     *
     * @param entry merge log entry
     */
    void recordMergeLog(DelegationMergeLogEntry entry);

    /**
     * Lists merge audit log entries for a delegation ordered by creation time.
     *
     * @param delegationId delegation ID
     * @return audit entries
     */
    List<DelegationMergeLogEntry> findMergeLogs(String delegationId);
}
