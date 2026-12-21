package com.example.agentweb.app.orchestration;

import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.AgentDelegationRepository;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanEventRepository;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.WorkflowState;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Startup recovery reconciler for non-terminal {@code STATE_MACHINE} plans (D-09, T18).
 * Read-only phases interrupt orphaned delegations and re-dispatch safely; side-effect
 * phases preserve Lane/worktree state and park in {@link WorkflowState#NEEDS_INTERVENTION}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowRecoveryRunner {

    /** Error code recorded when restart interrupts a side-effect stage. */
    public static final String CODE_RESTART_UNKNOWN = "RESTART_RECOVERY_UNKNOWN";
    private static final Logger LOG = LoggerFactory.getLogger(WorkflowRecoveryRunner.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OrchestrationPlanRepository planRepository;
    private final AgentDelegationRepository delegationRepository;
    private final OrchestrationPlanEventRepository eventRepository;
    private final Clock clock;

    /**
     * Constructs the recovery runner.
     *
     * @param planRepository       plan write repository
     * @param delegationRepository delegation write repository
     * @param eventRepository      plan event stream repository
     * @param clock                wall clock
     */
    public WorkflowRecoveryRunner(OrchestrationPlanRepository planRepository,
                                  AgentDelegationRepository delegationRepository,
                                  OrchestrationPlanEventRepository eventRepository,
                                  Clock clock) {
        this.planRepository = Objects.requireNonNull(planRepository, "planRepository");
        this.delegationRepository = Objects.requireNonNull(delegationRepository, "delegationRepository");
        this.eventRepository = Objects.requireNonNull(eventRepository, "eventRepository");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Reconciles all non-terminal {@code STATE_MACHINE} plans.
     *
     * @param redispatch callback invoked for plans safe to re-dispatch (may be {@code null})
     * @return recovery summary counters
     */
    public RecoverySummary reconcile(WorkflowDispatchCallback redispatch) {
        int redispatched = 0;
        int movedToIntervention = 0;
        int interrupted = 0;
        int skippedHuman = 0;
        Instant now = clock.instant();
        List<OrchestrationPlan> active = planRepository.findNonTerminalStateMachinePlans();
        for (OrchestrationPlan plan : active) {
            WorkflowState state = plan.getWorkflowState();
            if (state.isWaitingForHuman()) {
                skippedHuman++;
                continue;
            }
            interrupted += interruptOrphansForPlan(plan.getId(), now);
            if (state == WorkflowState.CREATED || state.isReadOnlyPhase()) {
                if (redispatch != null) {
                    redispatch.redispatch(plan);
                }
                redispatched++;
            } else if (state.isSideEffectPhase()) {
                moveToIntervention(plan, state, now);
                movedToIntervention++;
            }
        }
        return new RecoverySummary(redispatched, movedToIntervention, interrupted, skippedHuman);
    }

    private int interruptOrphansForPlan(String planId, Instant now) {
        int count = 0;
        for (AgentDelegation del : delegationRepository.findByPlanId(planId)) {
            if (del.getStatus().isTerminal()) {
                continue;
            }
            if (del.interrupt("服务重启中断执行，保留 worktree 现场待确认", now)) {
                delegationRepository.update(del);
                count++;
            }
        }
        return count;
    }

    private void moveToIntervention(OrchestrationPlan plan, WorkflowState priorState, Instant now) {
        String summary = "服务重启中断有副作用阶段 " + priorState.name()
                + "，已保留 Lane 与 worktree 现场等待人工确认";
        plan.markNeedsIntervention(CODE_RESTART_UNKNOWN, summary, now);
        planRepository.update(plan);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("planId", plan.getId());
        body.put("fromState", priorState.name());
        body.put("workflowState", WorkflowState.NEEDS_INTERVENTION.name());
        body.put("errorCode", CODE_RESTART_UNKNOWN);
        body.put("summary", summary);
        String payload;
        try {
            payload = MAPPER.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize recovery event payload", ex);
        }
        eventRepository.append(plan.getId(), "workflow_state_changed", payload, now);
        LOG.warn("workflow-recovery-intervention planId={} priorState={}", plan.getId(), priorState);
    }

    /**
     * Callback invoked by {@link WorkflowRecoveryRunner} to re-dispatch safe read-only plans.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    @FunctionalInterface
    public interface WorkflowDispatchCallback {
        /**
         * Re-dispatches the given plan on the state-machine engine.
         *
         * @param plan plan safe to resume automatically
         */
        void redispatch(OrchestrationPlan plan);
    }

    /**
     * Immutable summary of one recovery pass.
     *
     * @param redispatched           plans safe for automatic re-dispatch
     * @param movedToIntervention    side-effect plans conservatively parked
     * @param interruptedDelegations orphan delegations transitioned to {@code INTERRUPTED}
     * @param skippedHumanWait       plans already waiting for human input
     * @since 2026-12-20
     */
    public record RecoverySummary(
            int redispatched,
            int movedToIntervention,
            int interruptedDelegations,
            int skippedHumanWait) {
    }
}
