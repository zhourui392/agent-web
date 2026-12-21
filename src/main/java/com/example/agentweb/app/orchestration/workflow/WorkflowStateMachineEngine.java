package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.orchestration.WorkflowArtifactStore;
import com.example.agentweb.app.orchestration.WorkflowVerdictParser.WorkflowVerdictParseException;
import com.example.agentweb.app.orchestration.workflow.WorkflowChildDispatcher.StageExecutionException;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.OrchestrationPlanStep;
import com.example.agentweb.domain.orchestration.StageArtifact;
import com.example.agentweb.domain.orchestration.WorkflowState;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Backend-resident state-machine driver executing automated stages on virtual threads.
 * Prevents duplicate concurrent execution per plan using in-process active tracking
 * combined with optimistic-lock updates in {@link OrchestrationPlanRepository} (R1, D-01).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowStateMachineEngine {

    private static final Logger LOG = LoggerFactory.getLogger(WorkflowStateMachineEngine.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OrchestrationPlanRepository planRepository;
    private final WorkflowFrontStageHandler frontHandler;
    private final WorkflowDeliveryStageHandler deliveryHandler;
    private final WorkflowReportHandler reportHandler;
    private WorkflowEventPublisher eventPublisher;
    private WorkflowArtifactStore artifactStore;
    private final Clock clock;
    private final Set<String> runningPlans = ConcurrentHashMap.newKeySet();

    /**
     * Spring constructor.
     *
     * @param planRepository  plan repository
     * @param frontHandler    front-stage handler (U4)
     * @param deliveryHandler delivery-stage handler (U5)
     * @param reportHandler   optional report handler (U6)
     */
    @Autowired
    public WorkflowStateMachineEngine(OrchestrationPlanRepository planRepository,
                                      WorkflowFrontStageHandler frontHandler,
                                      WorkflowDeliveryStageHandler deliveryHandler,
                                      @Autowired(required = false) WorkflowReportHandler reportHandler) {
        this(planRepository, frontHandler, deliveryHandler, reportHandler, Clock.systemUTC());
    }

    /**
     * Full constructor for tests.
     *
     * @param planRepository  plan repository
     * @param frontHandler    front-stage handler
     * @param deliveryHandler delivery-stage handler
     * @param reportHandler   optional report handler
     * @param clock           wall clock
     */
    public WorkflowStateMachineEngine(OrchestrationPlanRepository planRepository,
                                      WorkflowFrontStageHandler frontHandler,
                                      WorkflowDeliveryStageHandler deliveryHandler,
                                      WorkflowReportHandler reportHandler,
                                      Clock clock) {
        this.planRepository = Objects.requireNonNull(planRepository, "planRepository");
        this.frontHandler = Objects.requireNonNull(frontHandler, "frontHandler");
        this.deliveryHandler = Objects.requireNonNull(deliveryHandler, "deliveryHandler");
        this.reportHandler = reportHandler;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Autowired(required = false)
    void setEventPublisher(WorkflowEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Autowired(required = false)
    void setArtifactStore(WorkflowArtifactStore artifactStore) {
        this.artifactStore = artifactStore;
    }

    /**
     * Asynchronously schedules advancement for {@code planId} on a virtual thread.
     * Safe to invoke multiple times concurrently; duplicate calls collapse cleanly.
     *
     * @param planId target plan ID
     */
    public void kick(String planId) {
        if (planId == null || planId.isBlank() || !runningPlans.add(planId)) {
            return;
        }
        Thread.ofVirtual().name("workflow-sm-" + planId).start(() -> {
            try {
                advanceUntilParked(planId);
            } catch (RuntimeException ex) {
                LOG.error("workflow-engine-failed planId={}", planId, ex);
                parkOnUnexpectedFailure(planId, ex);
            } finally {
                runningPlans.remove(planId);
            }
        });
    }

    /**
     * Synchronously advances a plan until it hits a human-wait state, terminal state,
     * or parks for {@code REPORTING} when no {@link WorkflowReportHandler} is registered.
     *
     * @param planId target plan ID
     */
    public void advanceUntilParked(String planId) {
        while (true) {
            OrchestrationPlan plan = planRepository.findById(planId).orElse(null);
            if (plan == null) {
                return;
            }
            WorkflowState state = plan.getWorkflowState();
            if (state == null || state.isTerminal() || state.isWaitingForHuman()) {
                return;
            }
            try {
                if (!stepOnce(plan, state)) {
                    return;
                }
            } catch (RuntimeException ex) {
                parkOnUnexpectedFailure(planId, ex);
                return;
            }
        }
    }

    /**
     * Returns whether a plan is currently executing on this engine.
     *
     * @param planId plan ID
     * @return {@code true} if active
     */
    public boolean isRunning(String planId) {
        return runningPlans.contains(planId);
    }

    private boolean stepOnce(OrchestrationPlan plan, WorkflowState state) {
        return switch (state) {
            case CREATED -> startClarifying(plan);
            case CLARIFYING -> {
                frontHandler.handleClarifying(plan);
                yield true;
            }
            case RESEARCHING -> {
                frontHandler.handleResearching(plan);
                yield true;
            }
            case DESIGNING -> {
                frontHandler.handleDesigning(plan);
                yield true;
            }
            case DESIGN_VERIFYING -> {
                frontHandler.handleDesignVerifying(plan, null, collectActivePlanFootprints(plan.getId()));
                yield true;
            }
            case SPLITTING_TASKS -> {
                deliveryHandler.handleSplittingTasks(plan);
                yield true;
            }
            case PROVISIONING_LANE -> {
                deliveryHandler.handleProvisioningLane(plan);
                yield true;
            }
            case EXECUTING_UNITS -> {
                deliveryHandler.handleExecutingUnits(plan);
                yield true;
            }
            case TESTING_VERIFYING -> {
                deliveryHandler.handleTestingVerifying(plan);
                yield true;
            }
            case REPORTING -> handleReporting(plan);
            default -> false;
        };
    }

    private void parkOnUnexpectedFailure(String planId, RuntimeException ex) {
        OrchestrationPlan current = planRepository.findById(planId).orElse(null);
        if (current == null || current.getWorkflowState() == null
                || current.getWorkflowState().isTerminal()
                || current.getWorkflowState() == WorkflowState.NEEDS_INTERVENTION) {
            return;
        }
        String code = resolveFailureCode(ex);
        String summary = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        Instant now = clock.instant();
        current.markNeedsIntervention(code, summary, now);
        planRepository.update(current);
        if (eventPublisher != null) {
            eventPublisher.publish(planId, WorkflowEventPublisher.EVT_STATE_CHANGED,
                    WorkflowState.NEEDS_INTERVENTION.name(), Map.of("errorCode", code, "summary", summary));
        }
    }

    private Map<String, List<String>> collectActivePlanFootprints(String excludePlanId) {
        Map<String, List<String>> footprints = new LinkedHashMap<>();
        List<OrchestrationPlan> active = planRepository.findNonTerminalStateMachinePlans();
        if (active == null) {
            return footprints;
        }
        for (OrchestrationPlan other : active) {
            if (other == null || excludePlanId.equals(other.getId())) {
                continue;
            }
            List<String> files = extractFootprint(other);
            if (!files.isEmpty()) {
                footprints.put(other.getId(), files);
            }
        }
        return footprints;
    }

    @SuppressWarnings("unchecked")
    private List<String> extractFootprint(OrchestrationPlan other) {
        List<String> files = new ArrayList<>();
        if (other.getSteps() != null) {
            for (OrchestrationPlanStep step : other.getSteps()) {
                files.addAll(step.getFileScope());
            }
        }
        if (!files.isEmpty() || artifactStore == null) {
            return files;
        }
        List<StageArtifact> artifacts = other.getArtifacts();
        for (int i = artifacts.size() - 1; i >= 0; i--) {
            StageArtifact a = artifacts.get(i);
            if ("DESIGN_FOOTPRINT".equals(a.artifactType())) {
                try {
                    String json = artifactStore.readArtifactText(other.getId(), a.relativePath());
                    Map<String, Object> parsed = MAPPER.readValue(json, Map.class);
                    Object raw = parsed.get("fileFootprint");
                    return raw instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
                } catch (RuntimeException | JsonProcessingException ex) {
                    return List.of();
                }
            }
        }
        return List.of();
    }

    private static String resolveFailureCode(RuntimeException ex) {
        if (ex instanceof StageExecutionException stageEx && stageEx.getErrorCode() != null) {
            return stageEx.getErrorCode();
        }
        if (ex instanceof WorkflowVerdictParseException) {
            return "VERDICT_SCHEMA_INVALID";
        }
        return "STAGE_EXECUTION_FAILED";
    }

    private boolean startClarifying(OrchestrationPlan plan) {
        plan.transitionTo(WorkflowState.CLARIFYING, "engine start", clock.instant());
        planRepository.update(plan);
        return true;
    }

    private boolean handleReporting(OrchestrationPlan plan) {
        if (reportHandler == null) {
            return false;
        }
        reportHandler.handleReporting(plan);
        return true;
    }

    /**
     * Extension seam implemented by U6 ({@code WorkflowReportService}) to transition
     * {@code REPORTING -> READY_FOR_REVIEW} with a one-page acceptance report.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    @FunctionalInterface
    public interface WorkflowReportHandler {
        /**
         * Generates the final acceptance report and moves {@code plan} to {@code READY_FOR_REVIEW}.
         *
         * @param plan plan in {@link WorkflowState#REPORTING}
         */
        void handleReporting(OrchestrationPlan plan);
    }

    /**
     * Convenience constant list documenting supported automated states.
     *
     * @return immutable list of automated states
     */
    public static List<WorkflowState> automatedStates() {
        return List.of(
                WorkflowState.CREATED, WorkflowState.CLARIFYING, WorkflowState.RESEARCHING,
                WorkflowState.DESIGNING, WorkflowState.DESIGN_VERIFYING, WorkflowState.SPLITTING_TASKS,
                WorkflowState.PROVISIONING_LANE, WorkflowState.EXECUTING_UNITS,
                WorkflowState.TESTING_VERIFYING, WorkflowState.REPORTING);
    }
}
