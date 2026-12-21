package com.example.agentweb.app.orchestration.inbox;

import com.example.agentweb.app.lane.LaneQueryService;
import com.example.agentweb.app.orchestration.WorkflowArtifactStore;
import com.example.agentweb.app.orchestration.WorkflowArtifactStore.ArtifactWriteRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowBucketCounts;
import com.example.agentweb.app.orchestration.workflow.WorkflowEventPublisher;
import com.example.agentweb.app.orchestration.workflow.WorkflowStateMachineEngine;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.AgentDelegationRepository;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.StageArtifact;
import com.example.agentweb.domain.orchestration.WorkflowState;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Generates the one-page decision report when a {@code STATE_MACHINE} plan enters
 * {@link WorkflowState#REPORTING}, saves it via {@link WorkflowArtifactStore}, and
 * advances the plan to {@link WorkflowState#READY_FOR_REVIEW}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Service
public class WorkflowReportService implements WorkflowReportHandler,
        WorkflowStateMachineEngine.WorkflowReportHandler {

    private final OrchestrationPlanRepository planRepository;
    private final AgentDelegationRepository delegationRepository;
    private final LaneQueryService laneQueryService;
    private final WorkflowArtifactStore artifactStore;
    private final WorkflowInboxQueryService queryService;
    private WorkflowEventPublisher eventPublisher;
    private Clock clock;

    /**
     * Constructs the report service.
     *
     * @param planRepository       plan repository
     * @param delegationRepository delegation repository
     * @param laneQueryService     lane query service
     * @param artifactStore        artifact store
     * @param queryService         inbox query service for refreshed counts
     */
    public WorkflowReportService(OrchestrationPlanRepository planRepository,
                                 AgentDelegationRepository delegationRepository,
                                 LaneQueryService laneQueryService,
                                 WorkflowArtifactStore artifactStore,
                                 WorkflowInboxQueryService queryService) {
        this.planRepository = planRepository;
        this.delegationRepository = delegationRepository;
        this.laneQueryService = laneQueryService;
        this.artifactStore = artifactStore;
        this.queryService = queryService;
        this.clock = Clock.systemUTC();
    }

    /**
     * Injects the workflow event publisher.
     *
     * @param eventPublisher event publisher
     */
    @Autowired
    public void setEventPublisher(WorkflowEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    /**
     * Injects the wall clock.
     *
     * @param clock wall clock
     */
    @Autowired
    public void setClock(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void handleReporting(OrchestrationPlan plan) {
        if (plan != null) {
            generateReport(plan.getId());
        }
    }

    @Override
    public OrchestrationPlan generateReport(String planId) {
        OrchestrationPlan plan = planRepository.findById(planId)
                .orElseThrow(() -> new WorkflowNotFoundException("Plan not found: " + planId));
        if (plan.getWorkflowState() != WorkflowState.REPORTING) {
            throw new WorkflowConflictException("Plan is not in REPORTING state: " + plan.getWorkflowState());
        }
        Instant now = clock.instant();
        List<AgentDelegation> delegations = delegationRepository.findByPlanId(planId);
        Optional<LaneWorkspace> lane = laneQueryService.findActiveLaneByPlanId(planId);
        String markdown = buildMarkdownReport(plan, delegations, lane.orElse(null));
        StageArtifact artifact = artifactStore.saveArtifact(new ArtifactWriteRequest(
                planId,
                WorkflowState.REPORTING.name(),
                "REPORT",
                "report/final-report.md",
                markdown,
                "One-page acceptance report for " + plan.getTitle(),
                now));
        plan.addArtifact(artifact, now);
        plan.transitionTo(WorkflowState.READY_FOR_REVIEW, "Final report generated", now);
        planRepository.update(plan);
        publishReportEvents(plan, artifact);
        return plan;
    }

    private String buildMarkdownReport(OrchestrationPlan plan,
                                         List<AgentDelegation> delegations,
                                         LaneWorkspace lane) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(plan.getTitle()).append("\n\n");
        sb.append("- Plan ID: `").append(plan.getId()).append("`\n");
        sb.append("- HITL Policy: `").append(plan.getHitlPolicy()).append("`\n");
        sb.append("- Design Required: `").append(plan.isDesignRequired()).append("`\n\n");
        appendLaneSection(sb, lane);
        appendArtifactSection(sb, plan.getArtifacts());
        appendDelegationSection(sb, delegations);
        appendWarningsSection(sb, plan.getConflictWarnings());
        return sb.toString();
    }

    private void appendLaneSection(StringBuilder sb, LaneWorkspace lane) {
        sb.append("## Lane Isolation\n\n");
        if (lane == null) {
            sb.append("No active lane attached.\n\n");
            return;
        }
        sb.append("- Slot: `").append(lane.getSlot()).append("`\n");
        sb.append("- Vibe Tag: `").append(lane.getVibeTag()).append("`\n");
        sb.append("- Ports: `").append(lane.getAllocatedPorts()).append("`\n");
        sb.append("- Branch: `").append(lane.branchName()).append("` (local only, never pushed)\n\n");
    }

    private void appendArtifactSection(StringBuilder sb, List<StageArtifact> artifacts) {
        sb.append("## Stage Artifacts\n\n");
        if (artifacts.isEmpty()) {
            sb.append("None recorded.\n\n");
            return;
        }
        for (StageArtifact art : artifacts) {
            sb.append("- [").append(art.stagePhase()).append("] `").append(art.relativePath())
                    .append("` (sha256: `").append(art.sha256()).append("`): ").append(art.summary()).append("\n");
        }
        sb.append("\n");
    }

    private void appendDelegationSection(StringBuilder sb, List<AgentDelegation> delegations) {
        sb.append("## Unit & Stage Executions\n\n");
        if (delegations.isEmpty()) {
            sb.append("No delegations recorded.\n\n");
            return;
        }
        for (AgentDelegation del : delegations) {
            sb.append("- `").append(del.getId()).append("` phase=`").append(del.getStagePhase())
                    .append("` unit=`").append(del.getUnitId()).append("` status=`").append(del.getStatus())
                    .append("`\n");
        }
        sb.append("\n");
    }

    private void appendWarningsSection(StringBuilder sb, List<String> warnings) {
        if (warnings == null || warnings.isEmpty()) {
            return;
        }
        sb.append("## Conflict Warnings\n\n");
        for (String warning : warnings) {
            sb.append("- ").append(warning).append("\n");
        }
        sb.append("\n");
    }

    private void publishReportEvents(OrchestrationPlan plan, StageArtifact artifact) {
        if (eventPublisher == null) {
            return;
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("reportPath", artifact.relativePath());
        detail.put("sha256", artifact.sha256());
        detail.put("summary", artifact.summary());
        eventPublisher.publish(plan.getId(), WorkflowEventPublisher.EVT_REPORT_READY,
                plan.getWorkflowState().name(), detail);
        WorkflowBucketCounts counts = queryService.countBuckets(plan.getOwnerUserId(), false, false);
        eventPublisher.publish(plan.getId(), WorkflowEventPublisher.EVT_INBOX_SUMMARY_UPDATED,
                plan.getWorkflowState().name(), Map.of("counts", counts));
    }
}
