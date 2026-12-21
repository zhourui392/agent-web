package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.lane.LaneProvisioningPort;
import com.example.agentweb.app.orchestration.WorkflowArtifactStore;
import com.example.agentweb.app.orchestration.WorkflowArtifactStore.ArtifactWriteRequest;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner.CommandExecutionRequest;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner.CommandExecutionResult;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner.CommandTier;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.ClarifyVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.DesignReviewVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.DesignVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.ResearchVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictParser;
import com.example.agentweb.app.orchestration.workflow.WorkflowChildDispatcher.ParsedStageResult;
import com.example.agentweb.app.orchestration.workflow.WorkflowChildDispatcher.StageDispatchRequest;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.StageArtifact;
import com.example.agentweb.domain.orchestration.WorkflowState;
import com.example.agentweb.domain.worktree.WorkspacePathPolicy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Handles front-half read-only workflow stages (U4): {@code CLARIFYING}, {@code RESEARCHING},
 * {@code DESIGNING}, and {@code DESIGN_VERIFYING}. Never allocates a Lane, port, or worktree (D-05, T6).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowFrontStageHandler {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int GATE_TIMEOUT_SECONDS = 120;
    private static final int GATE_MAX_OUTPUT_BYTES = 16_384;

    private final WorkflowChildDispatcher dispatcher;
    private final WorkflowVerdictParser verdictParser;
    private final WorkflowArtifactStore artifactStore;
    private final OrchestrationPlanRepository planRepository;
    private final WorkflowEventPublisher eventPublisher;
    private LaneProvisioningPort lanePort;
    private WorkflowCommandRunner commandRunner;
    private WorkspacePathPolicy pathPolicy;
    private final Clock clock;

    /**
     * Spring constructor using direct bean dependencies.
     *
     * @param dispatcher     child dispatcher
     * @param verdictParser  stdout verdict parser
     * @param artifactStore  artifact store
     * @param planRepository plan repository
     * @param eventPublisher event publisher
     */
    @Autowired
    public WorkflowFrontStageHandler(WorkflowChildDispatcher dispatcher,
                                     WorkflowVerdictParser verdictParser,
                                     WorkflowArtifactStore artifactStore,
                                     OrchestrationPlanRepository planRepository,
                                     WorkflowEventPublisher eventPublisher) {
        this(new CoreDeps(dispatcher, verdictParser, artifactStore, planRepository),
                eventPublisher, null, null, Clock.systemUTC());
    }

    @Autowired(required = false)
    void setLanePort(LaneProvisioningPort lanePort) {
        this.lanePort = lanePort;
    }

    @Autowired(required = false)
    void setCommandRunner(WorkflowCommandRunner commandRunner) {
        this.commandRunner = commandRunner;
    }

    @Autowired(required = false)
    void setPathPolicy(WorkspacePathPolicy pathPolicy) {
        this.pathPolicy = pathPolicy;
    }

    /**
     * Full constructor for tests.
     *
     * @param deps           core dependencies
     * @param eventPublisher event publisher
     * @param lanePort       optional lane port (read-only conflict checks only)
     * @param commandRunner  optional deterministic design gate runner
     * @param clock          wall clock
     */
    public WorkflowFrontStageHandler(CoreDeps deps,
                                     WorkflowEventPublisher eventPublisher,
                                     LaneProvisioningPort lanePort,
                                     WorkflowCommandRunner commandRunner,
                                     Clock clock) {
        Objects.requireNonNull(deps, "deps");
        this.dispatcher = Objects.requireNonNull(deps.dispatcher(), "dispatcher");
        this.verdictParser = Objects.requireNonNull(deps.verdictParser(), "verdictParser");
        this.artifactStore = Objects.requireNonNull(deps.artifactStore(), "artifactStore");
        this.planRepository = Objects.requireNonNull(deps.planRepository(), "planRepository");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
        this.lanePort = lanePort;
        this.commandRunner = commandRunner;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Runs {@code CLARIFYING}: parks in {@code WAITING_CLARIFICATION} when ambiguous, else {@code RESEARCHING}.
     *
     * @param plan plan in {@link WorkflowState#CLARIFYING}
     */
    public void handleClarifying(OrchestrationPlan plan) {
        String prompt = WorkflowStagePrompts.clarify(plan);
        ParsedStageResult<ClarifyVerdict> result = dispatcher.runVerdictStage(
                readOnlyRequest(plan, "CLARIFYING", WorkflowChildDispatcher.ROLE_SCOUT, prompt, 1),
                verdictParser::parseClarify);
        ClarifyVerdict verdict = result.verdict();
        Instant now = clock.instant();
        if (verdict.needsClarification()) {
            String questionsJson = toJson(Map.of(
                    "questions", verdict.questions(),
                    "acceptanceCriteria", safeList(verdict.acceptanceCriteria()),
                    "scope", safeList(verdict.scope())));
            plan.requestClarification(questionsJson, now);
            planRepository.update(plan);
            eventPublisher.publish(plan.getId(), WorkflowEventPublisher.EVT_CLARIFICATION_REQUESTED,
                    plan.getWorkflowState().name(), Map.of("questions", verdict.questions()));
            return;
        }
        plan.transitionTo(WorkflowState.RESEARCHING, "requirement clear", now);
        planRepository.update(plan);
        emitStateChanged(plan, "CLARIFYING");
    }

    /**
     * Runs {@code RESEARCHING}: enforces 4-item small-feature exemption unless {@code forceDesign} is set.
     *
     * @param plan plan in {@link WorkflowState#RESEARCHING}
     */
    public void handleResearching(OrchestrationPlan plan) {
        String prompt = WorkflowStagePrompts.research(plan);
        ParsedStageResult<ResearchVerdict> result = dispatcher.runVerdictStage(
                readOnlyRequest(plan, "RESEARCHING", WorkflowChildDispatcher.ROLE_SCOUT, prompt, 1),
                verdictParser::parseResearch);
        ResearchVerdict verdict = result.verdict();
        Instant now = clock.instant();
        StageArtifact artifact = artifactStore.saveArtifact(new ArtifactWriteRequest(
                plan.getId(), "RESEARCHING", "RESEARCH_DOC", "research/summary.json",
                toJson(verdict), "Research findings", now));
        plan.addArtifact(artifact, now);
        boolean mustDesign = plan.isDesignRequired() || verdict.designRequired() || !verdict.exempt();
        plan.recordResearchDecision(mustDesign, now);
        planRepository.update(plan);
        emitStateChanged(plan, "RESEARCHING");
    }

    /**
     * Runs {@code DESIGNING} in read-only verdict mode and stores the design markdown artifact.
     *
     * @param plan plan in {@link WorkflowState#DESIGNING}
     */
    public void handleDesigning(OrchestrationPlan plan) {
        int round = plan.getRetryCounts().logicRetriesFor("DESIGN_VERIFYING") + 1;
        String prompt = WorkflowStagePrompts.design(plan, plan.getApprovalComment());
        ParsedStageResult<DesignVerdict> result = dispatcher.runVerdictStage(
                readOnlyRequest(plan, "DESIGNING", WorkflowChildDispatcher.ROLE_ARCHITECT, prompt, round),
                verdictParser::parseDesign);
        DesignVerdict verdict = result.verdict();
        Instant now = clock.instant();
        StageArtifact doc = artifactStore.saveArtifact(new ArtifactWriteRequest(
                plan.getId(), "DESIGNING", "DESIGN_DOC", "design/round-" + round + ".md",
                verdict.markdownContent(), verdict.summary(), now));
        StageArtifact footprint = artifactStore.saveArtifact(new ArtifactWriteRequest(
                plan.getId(), "DESIGNING", "DESIGN_FOOTPRINT", "design/footprint.json",
                toJson(Map.of("fileFootprint", safeList(verdict.fileFootprint()))), "Design footprint", now));
        plan.addArtifact(doc, now);
        plan.addArtifact(footprint, now);
        plan.transitionTo(WorkflowState.DESIGN_VERIFYING, "design artifact ready", now);
        planRepository.update(plan);
        emitStateChanged(plan, "DESIGNING");
    }

    /**
     * Runs {@code DESIGN_VERIFYING}: optional deterministic gate + independent reviewer + conflict scan.
     *
     * @param plan                 plan in {@link WorkflowState#DESIGN_VERIFYING}
     * @param gateCommand          optional deterministic design gate command
     * @param activePlanFootprints active lane plans' file footprints for OQ-2 conflict warnings
     */
    public void handleDesignVerifying(OrchestrationPlan plan, String gateCommand,
                                      Map<String, List<String>> activePlanFootprints) {
        Instant now = clock.instant();
        String gateError = runOptionalDesignGate(plan, gateCommand);
        if (gateError != null) {
            recordDesignRejection(plan, "Design gate failed: " + gateError, now);
            return;
        }
        String designMarkdown = latestArtifactContent(plan, "DESIGN_DOC");
        int round = plan.getRetryCounts().logicRetriesFor("DESIGN_VERIFYING") + 1;
        String prompt = WorkflowStagePrompts.designReview(plan, designMarkdown);
        ParsedStageResult<DesignReviewVerdict> result = dispatcher.runVerdictStage(
                readOnlyRequest(plan, "DESIGN_VERIFYING", WorkflowChildDispatcher.ROLE_DESIGN_REVIEWER, prompt, round),
                verdictParser::parseDesignReview);
        DesignReviewVerdict verdict = result.verdict();
        if (!verdict.passed()) {
            recordDesignRejection(plan, "P1 design review issues: " + verdict.p1Issues(), now);
            return;
        }
        List<String> warnings = detectFootprintWarnings(plan, activePlanFootprints);
        plan.updateConflictWarnings(warnings, now);
        WorkflowState next = plan.getHitlPolicy() == HitlPolicy.AUTO
                ? WorkflowState.SPLITTING_TASKS : WorkflowState.WAITING_DESIGN_APPROVAL;
        plan.transitionTo(next, "design review passed", now);
        planRepository.update(plan);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("reviewVerdict", verdict.summary());
        detail.put("conflictWarnings", warnings);
        eventPublisher.publish(plan.getId(), WorkflowEventPublisher.EVT_DESIGN_READY,
                plan.getWorkflowState().name(), detail);
    }

    private void recordDesignRejection(OrchestrationPlan plan, String reason, Instant now) {
        plan.recordRetryAttempt("DESIGN_VERIFYING", false);
        if (plan.hasExceededLogicRetryLimit("DESIGN_VERIFYING")) {
            plan.markNeedsIntervention("DESIGN_RETRY_EXCEEDED", reason, now);
        } else {
            plan.transitionTo(WorkflowState.DESIGNING, reason, now);
        }
        planRepository.update(plan);
        emitStateChanged(plan, "DESIGN_VERIFYING");
    }

    private List<String> detectFootprintWarnings(OrchestrationPlan plan,
                                                 Map<String, List<String>> activePlanFootprints) {
        if (lanePort == null || activePlanFootprints == null || activePlanFootprints.isEmpty()) {
            return List.of();
        }
        List<String> candidate = readFootprintList(plan);
        if (candidate.isEmpty()) {
            return List.of();
        }
        return lanePort.detectFileFootprintConflicts(plan.getId(), candidate, activePlanFootprints);
    }

    @SuppressWarnings("unchecked")
    private List<String> readFootprintList(OrchestrationPlan plan) {
        String json = latestArtifactContent(plan, "DESIGN_FOOTPRINT");
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            Map<String, Object> map = MAPPER.readValue(json, Map.class);
            Object raw = map.get("fileFootprint");
            return raw instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    private String runOptionalDesignGate(OrchestrationPlan plan, String gateCommand) {
        String root = resolveWorkspaceRoot(plan);
        if (commandRunner == null || gateCommand == null || gateCommand.isBlank()
                || ".".equals(root)) {
            return null;
        }
        Path cwd = Path.of(root);
        try {
            CommandExecutionResult res = commandRunner.execute(new CommandExecutionRequest(
                    gateCommand, CommandTier.L0, cwd, List.of(cwd), Collections.emptyMap(),
                    null, Duration.ofSeconds(GATE_TIMEOUT_SECONDS), GATE_MAX_OUTPUT_BYTES));
            return (res.exitCode() == 0 && !res.timedOut()) ? null : res.outputTail();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return "Design gate interrupted";
        }
    }

    private String latestArtifactContent(OrchestrationPlan plan, String artifactType) {
        List<StageArtifact> artifacts = plan.getArtifacts();
        for (int i = artifacts.size() - 1; i >= 0; i--) {
            StageArtifact a = artifacts.get(i);
            if (artifactType.equals(a.artifactType())) {
                return artifactStore.readArtifactText(plan.getId(), a.relativePath());
            }
        }
        return "";
    }

    private StageDispatchRequest readOnlyRequest(OrchestrationPlan plan, String phase,
                                                 String role, String prompt, int attempt) {
        String ws = resolveWorkspaceRoot(plan);
        return new StageDispatchRequest(plan, phase, role, prompt, ws, null, attempt,
                DelegationWorkspaceMode.READ_ONLY);
    }

    private String resolveWorkspaceRoot(OrchestrationPlan plan) {
        String root = plan.getWorkspaceRoot();
        if (root != null && !root.isBlank()) {
            return root;
        }
        return pathPolicy != null ? pathPolicy.defaultWorkspaceRoot().orElse(".") : ".";
    }

    private void emitStateChanged(OrchestrationPlan plan, String fromState) {
        eventPublisher.publish(plan.getId(), WorkflowEventPublisher.EVT_STATE_CHANGED,
                plan.getWorkflowState().name(), Map.of("fromState", fromState));
    }

    private static List<String> safeList(List<String> list) {
        return list == null ? List.of() : list;
    }

    private static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize front-stage JSON", ex);
        }
    }

    /** Core dependency bundle keeping constructor parameter count concise.
     * @param dispatcher child dispatcher
     * @param verdictParser stdout verdict parser
     * @param artifactStore artifact store
     * @param planRepository plan repository
     * @since 2026-12-20 */
    public record CoreDeps(
            WorkflowChildDispatcher dispatcher,
            WorkflowVerdictParser verdictParser,
            WorkflowArtifactStore artifactStore,
            OrchestrationPlanRepository planRepository) {
    }
}
