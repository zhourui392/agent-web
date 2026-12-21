package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.lane.LaneModels.AllocateLaneRequest;
import com.example.agentweb.app.lane.LaneModels.AllocateUnitWorktreeRequest;
import com.example.agentweb.app.lane.LaneModels.CleanupUnitWorktreeRequest;
import com.example.agentweb.app.lane.LaneModels.IntegrateUnitWorktreeRequest;
import com.example.agentweb.app.lane.LaneModels.SecondaryUnitWorktree;
import com.example.agentweb.app.lane.LaneModels.UnitMergeResult;
import com.example.agentweb.app.lane.LaneProvisioningPort;
import com.example.agentweb.app.orchestration.WorkflowArtifactStore;
import com.example.agentweb.app.orchestration.WorkflowArtifactStore.ArtifactWriteRequest;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner.CommandExecutionRequest;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner.CommandExecutionResult;
import com.example.agentweb.app.orchestration.WorkflowCommandRunner.CommandTier;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.CodeReviewVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.SplitTasksVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.VerifierVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictParser;
import com.example.agentweb.app.orchestration.workflow.WorkflowChildDispatcher.ChildRunResult;
import com.example.agentweb.app.orchestration.workflow.WorkflowChildDispatcher.ParsedStageResult;
import com.example.agentweb.app.orchestration.workflow.WorkflowChildDispatcher.StageDispatchRequest;
import com.example.agentweb.domain.lane.LaneRepoWorktree;
import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.lane.LaneServiceProfileRepository;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.domain.lane.LaneWorkspaceRepository;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.StageArtifact;
import com.example.agentweb.domain.orchestration.TaskUnit;
import com.example.agentweb.domain.orchestration.WorkflowRetryCounters;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Handles delivery workflow stages (U5): {@code SPLITTING_TASKS}, {@code PROVISIONING_LANE},
 * {@code EXECUTING_UNITS} (secondary unit worktree merged back to Lane ONLY), and
 * {@code TESTING_VERIFYING} (L0 -&gt; L1 -&gt; L2 + auto-fix + independent verifier).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowDeliveryStageHandler {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int CHECK_TIMEOUT_MINUTES = 10;
    private static final int CHECK_MAX_OUTPUT_BYTES = 32_768;
    private static final int MAX_UNIT_ATTEMPTS = WorkflowRetryCounters.MAX_UNIT_REVIEW_RETRIES + 1;

    private final CoreDeps core;
    private LaneProvisioningPort lanePort;
    private LaneWorkspaceRepository laneWorkspaceRepository;
    private LaneServiceProfileRepository profileRepository;
    private WorkflowCommandRunner commandRunner;
    private WorkspacePathPolicy pathPolicy;
    private final Clock clock;

    /**
     * Spring constructor using direct bean dependencies.
     *
     * @param dispatcher     child dispatcher
     * @param verdictParser  verdict parser
     * @param artifactStore  artifact store
     * @param planRepository plan repository
     * @param eventPublisher event publisher
     */
    @Autowired
    public WorkflowDeliveryStageHandler(WorkflowChildDispatcher dispatcher,
                                        WorkflowVerdictParser verdictParser,
                                        WorkflowArtifactStore artifactStore,
                                        OrchestrationPlanRepository planRepository,
                                        WorkflowEventPublisher eventPublisher) {
        this.core = new CoreDeps(dispatcher, verdictParser, artifactStore, planRepository, eventPublisher);
        this.clock = Clock.systemUTC();
    }

    /**
     * Full constructor for tests.
     *
     * @param core  core orchestration dependencies
     * @param lane  lane and command execution dependencies
     * @param clock wall clock
     */
    public WorkflowDeliveryStageHandler(CoreDeps core, LaneDeps lane, Clock clock) {
        this.core = Objects.requireNonNull(core, "core");
        Objects.requireNonNull(lane, "lane");
        this.lanePort = lane.lanePort();
        this.laneWorkspaceRepository = lane.laneWorkspaceRepository();
        this.profileRepository = lane.profileRepository();
        this.commandRunner = lane.commandRunner();
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Autowired(required = false)
    void setLanePort(LaneProvisioningPort lanePort) {
        this.lanePort = lanePort;
    }

    @Autowired(required = false)
    void setLaneWorkspaceRepository(LaneWorkspaceRepository laneWorkspaceRepository) {
        this.laneWorkspaceRepository = laneWorkspaceRepository;
    }

    @Autowired(required = false)
    void setProfileRepository(LaneServiceProfileRepository profileRepository) {
        this.profileRepository = profileRepository;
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
     * Splits plan into a validated acyclic {@link TaskUnit} DAG with disjoint parallel write scopes.
     *
     * @param plan plan in {@link WorkflowState#SPLITTING_TASKS}
     */
    public void handleSplittingTasks(OrchestrationPlan plan) {
        String prompt = WorkflowStagePrompts.splitTasks(plan, latestContextDoc(plan));
        ParsedStageResult<SplitTasksVerdict> result = core.dispatcher().runVerdictStage(
                new StageDispatchRequest(plan, "SPLITTING_TASKS", WorkflowChildDispatcher.ROLE_ARCHITECT,
                        prompt, defaultWs(plan), null, 1, DelegationWorkspaceMode.READ_ONLY),
                core.verdictParser()::parseSplitTasks);
        Instant now = clock.instant();
        List<TaskUnit> validated;
        try {
            validated = WorkflowUnitDagValidator.validateAndStage(result.verdict().units());
        } catch (IllegalArgumentException ex) {
            parkIntervention(plan, "DAG_INVALID", ex.getMessage(), now);
            return;
        }
        plan.replaceTaskUnits(validated.stream().map(TaskUnit::toPlanStep).toList(), now);
        plan.transitionTo(WorkflowState.PROVISIONING_LANE, "valid unit dag", now);
        core.planRepository().update(plan);
        core.eventPublisher().publish(plan.getId(), WorkflowEventPublisher.EVT_STATE_CHANGED,
                plan.getWorkflowState().name(), Map.of("unitCount", validated.size()));
    }

    /**
     * Provisions the task-level {@link LaneWorkspace} with slot, ports, vibe-tag, and multi-repo worktrees.
     *
     * @param plan plan in {@link WorkflowState#PROVISIONING_LANE}
     */
    public void handleProvisioningLane(OrchestrationPlan plan) {
        Instant now = clock.instant();
        LaneWorkspace allocated;
        try {
            allocated = lanePort.allocateLane(new AllocateLaneRequest(
                    plan.getId(), plan.getOwnerUserId(), plan.getTitle(),
                    plan.getTargetServices(), plan.getWorkspaceRoot(), null));
        } catch (RuntimeException ex) {
            parkIntervention(plan, "LANE_PROVISION_FAILED", ex.getMessage(), now);
            return;
        }
        plan.bindLane(allocated.getLaneId(), now);
        plan.transitionTo(WorkflowState.EXECUTING_UNITS, "lane active", now);
        core.planRepository().update(plan);
        core.eventPublisher().publish(plan.getId(), WorkflowEventPublisher.EVT_LANE_PROVISIONED,
                plan.getWorkflowState().name(), Map.of(
                        "laneId", allocated.getLaneId(), "slot", allocated.getSlot(),
                        "vibeTag", allocated.getVibeTag(), "allocatedPorts", allocated.getAllocatedPorts()));
    }

    /**
     * Executes all task units stage-by-stage using secondary worktrees merged ONLY back to the Lane branch.
     *
     * @param plan plan in {@link WorkflowState#EXECUTING_UNITS}
     */
    public void handleExecutingUnits(OrchestrationPlan plan) {
        LaneWorkspace workspace = laneWorkspaceRepository.findActiveByPlanId(plan.getId())
                .orElseThrow(() -> new IllegalStateException("Active lane missing for plan: " + plan.getId()));
        List<TaskUnit> units = plan.getSteps().stream().map(TaskUnit::fromPlanStep).toList();
        Set<String> completed = new LinkedHashSet<>();
        while (completed.size() < units.size()) {
            List<TaskUnit> ready = units.stream()
                    .filter(u -> !completed.contains(u.getUnitId()) && completed.containsAll(u.getDependsOn()))
                    .toList();
            if (ready.isEmpty()) {
                parkIntervention(plan, "UNIT_SCHEDULE_DEADLOCK", "No runnable TaskUnits left", clock.instant());
                return;
            }
            for (TaskUnit unit : ready) {
                if (!executeSingleUnit(plan, workspace, unit)) {
                    return;
                }
                completed.add(unit.getUnitId());
            }
        }
        plan.transitionTo(WorkflowState.TESTING_VERIFYING, "all units merged to lane", clock.instant());
        core.planRepository().update(plan);
        core.eventPublisher().publish(plan.getId(), WorkflowEventPublisher.EVT_STATE_CHANGED,
                plan.getWorkflowState().name(), Map.of("fromState", "EXECUTING_UNITS"));
    }

    /**
     * Runs L0 -&gt; L1 -&gt; L2 checks, triggers bounded auto-fix (&lt;= 3 rounds), then runs independent verifier.
     *
     * @param plan plan in {@link WorkflowState#TESTING_VERIFYING}
     */
    public void handleTestingVerifying(OrchestrationPlan plan) {
        LaneWorkspace workspace = laneWorkspaceRepository.findActiveByPlanId(plan.getId())
                .orElseThrow(() -> new IllegalStateException("Active lane missing for plan: " + plan.getId()));
        StringBuilder summary = new StringBuilder();
        String failure = runTieredChecks(plan, workspace, summary);
        Instant now = clock.instant();
        if (failure != null) {
            recordTestFailure(plan, failure, now);
            return;
        }
        ParsedStageResult<VerifierVerdict> verified = core.dispatcher().runVerdictStage(
                new StageDispatchRequest(plan, "TESTING_VERIFYING", WorkflowChildDispatcher.ROLE_VERIFIER,
                        WorkflowStagePrompts.verifier(plan, summary.toString()),
                        primaryLaneRoot(workspace, plan), null, 1, DelegationWorkspaceMode.READ_ONLY),
                core.verdictParser()::parseVerifier);
        if (!verified.verdict().passed()) {
            recordTestFailure(plan, "Verifier failed: " + verified.verdict().summary(), now);
            return;
        }
        StageArtifact artifact = core.artifactStore().saveArtifact(new ArtifactWriteRequest(
                plan.getId(), "TESTING_VERIFYING", "VERIFICATION_JSON", "verification/result.json",
                toJson(verified.verdict()), verified.verdict().summary(), now));
        plan.addArtifact(artifact, now);
        plan.transitionTo(WorkflowState.REPORTING, "verification passed", now);
        core.planRepository().update(plan);
        core.eventPublisher().publish(plan.getId(), WorkflowEventPublisher.EVT_VERIFICATION_UPDATED,
                plan.getWorkflowState().name(), Map.of("passed", true, "summary", verified.verdict().summary()));
    }

    private boolean executeSingleUnit(OrchestrationPlan plan, LaneWorkspace workspace, TaskUnit unit) {
        String serviceId = resolveUnitServiceId(unit, workspace);
        String role = (unit.getRoleMention() == null || unit.getRoleMention().isBlank())
                ? WorkflowChildDispatcher.ROLE_CODER : unit.getRoleMention();
        String feedback = plan.getApprovalComment();
        for (int round = 1; round <= MAX_UNIT_ATTEMPTS; round++) {
            SecondaryUnitWorktree unitWt = lanePort.allocateUnitWorktree(
                    new AllocateUnitWorktreeRequest(workspace.getLaneId(), serviceId, unit.getUnitId(), round));
            ChildRunResult coded = core.dispatcher().runWithEnvRetry(new StageDispatchRequest(
                    plan, "EXECUTING_UNITS", role, WorkflowStagePrompts.codeUnit(unit, feedback),
                    unitWt.worktreePath(), unit.getUnitId(), round, DelegationWorkspaceMode.ISOLATED_WRITE));
            if (coded.scopeViolations() != null && !coded.scopeViolations().isEmpty()) {
                parkIntervention(plan, "SCOPE_VIOLATION",
                        "Unit " + unit.getUnitId() + " violated scope: " + coded.scopeViolations(), clock.instant());
                return false;
            }
            if (!coded.succeeded()) {
                parkIntervention(plan, coded.errorCode(), coded.errorSummary(), clock.instant());
                return false;
            }
            ParsedStageResult<CodeReviewVerdict> review = core.dispatcher().runVerdictStage(
                    new StageDispatchRequest(plan, "EXECUTING_UNITS", WorkflowChildDispatcher.ROLE_CODE_REVIEWER,
                            WorkflowStagePrompts.codeReview(unit, coded.outputText()),
                            unitWt.worktreePath(), unit.getUnitId(), round, DelegationWorkspaceMode.READ_ONLY),
                    core.verdictParser()::parseCodeReview);
            if (review.verdict().passed()) {
                return integrateAndCleanupUnit(plan, workspace, unit, unitWt);
            }
            plan.recordRetryAttempt("EXECUTING_UNITS", false);
            if (plan.hasExceededLogicRetryLimit("EXECUTING_UNITS")) {
                parkIntervention(plan, "UNIT_REVIEW_RETRY_EXCEEDED",
                        "Unit " + unit.getUnitId() + " rejected: " + review.verdict().p1Issues(), clock.instant());
                return false;
            }
            lanePort.cleanupUnitWorktree(new CleanupUnitWorktreeRequest(
                    workspace.getLaneId(), unitWt.serviceId(), unitWt));
            feedback = "Code review P1: " + review.verdict().p1Issues();
        }
        return false;
    }

    private boolean integrateAndCleanupUnit(OrchestrationPlan plan, LaneWorkspace workspace,
                                            TaskUnit unit, SecondaryUnitWorktree unitWt) {
        UnitMergeResult merged = lanePort.integrateUnitWorktree(new IntegrateUnitWorktreeRequest(
                workspace.getLaneId(), unitWt.serviceId(), unitWt,
                "feat(" + unit.getUnitId() + "): " + unit.getTitle(), plan.getOwnerUserId()));
        if (!merged.merged() || merged.conflict()) {
            parkIntervention(plan, "UNIT_MERGE_CONFLICT",
                    "Unit " + unit.getUnitId() + " merge failed: " + merged.summary(), clock.instant());
            return false;
        }
        lanePort.cleanupUnitWorktree(new CleanupUnitWorktreeRequest(
                workspace.getLaneId(), unitWt.serviceId(), unitWt));
        core.eventPublisher().publish(plan.getId(), WorkflowEventPublisher.EVT_UNIT_UPDATED,
                plan.getWorkflowState().name(), Map.of(
                        "unitId", unit.getUnitId(), "status", "MERGED_TO_LANE",
                        "afterCommit", merged.afterCommit() == null ? "" : merged.afterCommit()));
        return true;
    }

    private String runTieredChecks(OrchestrationPlan plan, LaneWorkspace workspace, StringBuilder summary) {
        List<String> ids = workspace.getRepos().stream().map(LaneRepoWorktree::getServiceId).toList();
        Map<String, LaneServiceProfile> profiles = new LinkedHashMap<>();
        if (profileRepository != null && !ids.isEmpty()) {
            for (LaneServiceProfile p : profileRepository.findByIds(ids)) {
                profiles.put(p.getServiceId(), p);
            }
        }
        for (CommandTier tier : List.of(CommandTier.L0, CommandTier.L1, CommandTier.L2)) {
            String err = runTier(plan, workspace, profiles, tier, summary);
            if (err != null) {
                return err;
            }
        }
        return null;
    }

    private String runTier(OrchestrationPlan plan, LaneWorkspace workspace,
                           Map<String, LaneServiceProfile> profiles, CommandTier tier, StringBuilder summary) {
        for (LaneRepoWorktree repo : workspace.getRepos()) {
            LaneServiceProfile profile = profiles.get(repo.getServiceId());
            if (profile == null) {
                continue;
            }
            Map<String, String> shellEnv = lanePort.renderShellEnv(workspace, repo.getServiceId());
            Path cwd = Path.of(repo.getWorktreePath());
            for (String cmd : checksForTier(profile, tier)) {
                CommandExecutionResult res = execCheck(cmd, tier, cwd, shellEnv, profile.getSharedEnvKey());
                summary.append(tier).append(" ").append(repo.getServiceId()).append(" exit=")
                        .append(res.exitCode()).append('\n');
                core.eventPublisher().publish(plan.getId(), WorkflowEventPublisher.EVT_VERIFICATION_UPDATED,
                        plan.getWorkflowState().name(), Map.of(
                                "tier", tier.name(), "serviceId", repo.getServiceId(),
                                "command", cmd, "exitCode", res.exitCode()));
                if (res.timedOut() || res.exitCode() != 0) {
                    return tier + " check failed (exit=" + res.exitCode() + "): " + res.outputTail();
                }
            }
        }
        return null;
    }

    private CommandExecutionResult execCheck(String cmd, CommandTier tier, Path cwd,
                                             Map<String, String> env, String sharedEnvKey) {
        try {
            return commandRunner.execute(new CommandExecutionRequest(
                    cmd, tier, cwd, List.of(cwd), env, sharedEnvKey,
                    Duration.ofMinutes(CHECK_TIMEOUT_MINUTES), CHECK_MAX_OUTPUT_BYTES));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new CommandExecutionResult(cmd, tier, -1, true, "Interrupted", 0L);
        }
    }

    private void recordTestFailure(OrchestrationPlan plan, String reason, Instant now) {
        plan.recordRetryAttempt("TESTING_VERIFYING", false);
        if (plan.hasExceededLogicRetryLimit("TESTING_VERIFYING")) {
            plan.markNeedsIntervention("TEST_RETRY_EXCEEDED", reason, now);
        } else {
            plan.transitionTo(WorkflowState.EXECUTING_UNITS, reason, now);
        }
        core.planRepository().update(plan);
        core.eventPublisher().publish(plan.getId(), WorkflowEventPublisher.EVT_STATE_CHANGED,
                plan.getWorkflowState().name(), Map.of("reason", reason));
    }

    private void parkIntervention(OrchestrationPlan plan, String code, String message, Instant now) {
        plan.markNeedsIntervention(code, message, now);
        core.planRepository().update(plan);
        core.eventPublisher().publish(plan.getId(), WorkflowEventPublisher.EVT_STATE_CHANGED,
                plan.getWorkflowState().name(), Map.of("errorCode", code, "summary", message));
    }

    private String latestContextDoc(OrchestrationPlan plan) {
        List<StageArtifact> artifacts = new ArrayList<>(plan.getArtifacts());
        for (int i = artifacts.size() - 1; i >= 0; i--) {
            StageArtifact a = artifacts.get(i);
            if ("DESIGN_DOC".equals(a.artifactType()) || "RESEARCH_DOC".equals(a.artifactType())) {
                return core.artifactStore().readArtifactText(plan.getId(), a.relativePath());
            }
        }
        return plan.getRequirementText();
    }

    private static List<String> checksForTier(LaneServiceProfile profile, CommandTier tier) {
        return switch (tier) {
            case L0 -> profile.getL0Checks();
            case L1 -> profile.getL1Checks();
            case L2 -> profile.getL2Checks();
        };
    }

    private static String resolveUnitServiceId(TaskUnit unit, LaneWorkspace workspace) {
        return !unit.getRepos().isEmpty() ? unit.getRepos().get(0) : workspace.getRepos().get(0).getServiceId();
    }

    private String primaryLaneRoot(LaneWorkspace workspace, OrchestrationPlan plan) {
        return !workspace.getRepos().isEmpty() ? workspace.getRepos().get(0).getWorktreePath() : defaultWs(plan);
    }

    private String defaultWs(OrchestrationPlan plan) {
        String root = plan.getWorkspaceRoot();
        if (root != null && !root.isBlank()) {
            return root;
        }
        return pathPolicy != null ? pathPolicy.defaultWorkspaceRoot().orElse(".") : ".";
    }

    private static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize verification JSON", ex);
        }
    }

    /** Core orchestration dependencies.
     * @param dispatcher child dispatcher
     * @param verdictParser verdict parser
     * @param artifactStore artifact store
     * @param planRepository plan repository
     * @param eventPublisher event publisher
     * @since 2026-12-20 */
    public record CoreDeps(
            WorkflowChildDispatcher dispatcher,
            WorkflowVerdictParser verdictParser,
            WorkflowArtifactStore artifactStore,
            OrchestrationPlanRepository planRepository,
            WorkflowEventPublisher eventPublisher) {
    }

    /** Lane and command execution dependencies.
     * @param lanePort lane provisioning port
     * @param laneWorkspaceRepository lane workspace repository
     * @param profileRepository service profile repository
     * @param commandRunner deterministic command runner
     * @since 2026-12-20 */
    public record LaneDeps(
            LaneProvisioningPort lanePort,
            LaneWorkspaceRepository laneWorkspaceRepository,
            LaneServiceProfileRepository profileRepository,
            WorkflowCommandRunner commandRunner) {
    }
}
