package com.example.agentweb.app.orchestration.inbox;

import com.example.agentweb.domain.orchestration.WorkflowState;

import java.util.List;
import java.util.Map;

/**
 * DTOs, bucket mapping, and view models for the state-machine workflow inbox
 * matching {@code contract-api-plan-*} and {@code frontend/js/lib/workflow-inbox-state.ts}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public final class WorkflowInboxModels {

    private WorkflowInboxModels() {
    }

    /**
     * Four inbox buckets grouping all 17 {@link WorkflowState} values.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    public enum WorkflowBucket {
        /** Tasks waiting for clarification, design approval, or human intervention. */
        ACTION_REQUIRED,
        /** Tasks actively advancing through automated pipeline stages. */
        RUNNING,
        /** Tasks ready for user acceptance review. */
        REVIEW,
        /** Completed, cancelled, or failed tasks. */
        ARCHIVED
    }

    /**
     * Maps a {@link WorkflowState} into its inbox bucket.
     *
     * @param state workflow state
     * @return corresponding bucket
     */
    public static WorkflowBucket bucketFor(WorkflowState state) {
        if (state == null) {
            return WorkflowBucket.ARCHIVED;
        }
        return switch (state) {
            case WAITING_CLARIFICATION, WAITING_DESIGN_APPROVAL, NEEDS_INTERVENTION ->
                    WorkflowBucket.ACTION_REQUIRED;
            case READY_FOR_REVIEW -> WorkflowBucket.REVIEW;
            case COMPLETED, CANCELLED, FAILED -> WorkflowBucket.ARCHIVED;
            default -> WorkflowBucket.RUNNING;
        };
    }

    /**
     * Computes allowed UI actions for the given workflow state.
     *
     * @param state workflow state
     * @return list of action identifiers
     */
    public static List<String> availableActionsFor(WorkflowState state) {
        if (state == null || state.isTerminal()) {
            return List.of();
        }
        return switch (state) {
            case WAITING_CLARIFICATION -> List.of("clarify", "cancel");
            case WAITING_DESIGN_APPROVAL -> List.of("approve_design", "reject_design", "cancel");
            case NEEDS_INTERVENTION -> List.of("resume", "cancel");
            case READY_FOR_REVIEW -> List.of("complete_keep_branch", "complete_merge_to_base", "rework", "cancel");
            default -> List.of("cancel");
        };
    }

    /**
     * Bucket count breakdown returned with inbox queries.
     *
     * @param actionRequired count in {@link WorkflowBucket#ACTION_REQUIRED}
     * @param running        count in {@link WorkflowBucket#RUNNING}
     * @param review         count in {@link WorkflowBucket#REVIEW}
     * @param archived       count in {@link WorkflowBucket#ARCHIVED}
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowBucketCounts(long actionRequired, long running, long review, long archived) {
    }

    /**
     * Request body for {@code POST /api/orchestration/plans}.
     *
     * @param title           task title
     * @param requirementText original requirement text
     * @param workspaceRoot   optional whitelisted workspace root
     * @param targetServices  optional target service IDs
     * @param hitlPolicy      optional policy ({@code TIERED}/{@code AUTO}/{@code CONSERVATIVE})
     * @param forceDesign     disable small-feature exemption
     * @param sourceSessionId optional source chat session ID
     * @param clientRequestId optional idempotency key
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowCreateRequest(String title,
                                        String requirementText,
                                        String workspaceRoot,
                                        List<String> targetServices,
                                        String hitlPolicy,
                                        Boolean forceDesign,
                                        String sourceSessionId,
                                        String clientRequestId) {
    }

    /**
     * Response body for {@code POST /api/orchestration/plans}.
     *
     * @param id              plan ID
     * @param title           task title
     * @param workflowState   current workflow state
     * @param hitlPolicy      frozen HITL policy
     * @param executionEngine always {@code STATE_MACHINE}
     * @param createdAt       creation epoch millis
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowCreateResponse(String id,
                                         String title,
                                         String workflowState,
                                         String hitlPolicy,
                                         String executionEngine,
                                         long createdAt) {
    }

    /**
     * Single user clarification answer.
     *
     * @param questionId     question ID
     * @param selectedOption chosen option text
     * @param freeText       free-text answer
     * @author zhourui
     * @since 2026-12-20
     */
    public record ClarificationAnswer(String questionId, String selectedOption, String freeText) {
    }

    /**
     * Request body for {@code POST /api/orchestration/plans/{planId}/clarifications}.
     *
     * @param expectedVersion optimistic lock version
     * @param answers         list of answers
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowClarifyRequest(Long expectedVersion, List<ClarificationAnswer> answers) {
    }

    /**
     * Request body for {@code POST /api/orchestration/plans/{planId}/design/{action}}.
     *
     * @param expectedVersion      optimistic lock version
     * @param comment              optional note (required for {@code reject})
     * @param waitForConflictLanes optional OQ-2 wait flag (default {@code false})
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowDesignDecisionRequest(Long expectedVersion,
                                                String comment,
                                                Boolean waitForConflictLanes) {
    }

    /**
     * Request body for {@code POST /api/orchestration/plans/{planId}/interventions/resume}.
     *
     * @param expectedVersion optimistic lock version
     * @param targetState     target resume state
     * @param guidance        optional operator instruction
     * @param resetRetries    whether to reset retry budget (default {@code true})
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowResumeRequest(Long expectedVersion,
                                        String targetState,
                                        String guidance,
                                        Boolean resetRetries) {
    }

    /**
     * Request body for {@code POST /api/orchestration/plans/{planId}/complete}.
     *
     * @param expectedVersion optimistic lock version
     * @param mode            {@code KEEP_BRANCH}/{@code MERGE_TO_BASE}/{@code REWORK}
     * @param releaseLane     whether to release lane slot & worktrees (default {@code true})
     * @param comment         optional note or rework guidance
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowCompleteRequest(Long expectedVersion,
                                          String mode,
                                          Boolean releaseLane,
                                          String comment) {
    }

    /**
     * Request body for {@code POST /api/orchestration/plans/{planId}/cancel}.
     *
     * @param expectedVersion optional optimistic lock version
     * @param releaseLane     whether to release lane worktrees (default {@code false})
     * @param reason          optional cancellation note
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowCancelRequest(Long expectedVersion, Boolean releaseLane, String reason) {
    }

    /**
     * Generic state transition response.
     *
     * @param id            plan ID
     * @param workflowState updated state
     * @param version       updated optimistic lock version
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowTransitionResponse(String id, String workflowState, long version) {
    }

    /**
     * Per-repository merge result returned by {@code MERGE_TO_BASE}.
     *
     * @param serviceId  service ID
     * @param repoPath   canonical main repo path
     * @param branchName lane integration branch
     * @param baseBranch base branch name
     * @param merged     whether merge succeeded
     * @param commit     resulting merge commit OID
     * @param conflict   whether conflict occurred
     * @param message    summary message
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowMergeResult(String serviceId,
                                      String repoPath,
                                      String branchName,
                                      String baseBranch,
                                      boolean merged,
                                      String commit,
                                      boolean conflict,
                                      String message) {
    }

    /**
     * Response body for {@code POST /api/orchestration/plans/{planId}/complete}.
     *
     * @param id            plan ID
     * @param workflowState updated state
     * @param mergeResults  optional merge details for {@code MERGE_TO_BASE}
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowCompleteResponse(String id,
                                           String workflowState,
                                           List<WorkflowMergeResult> mergeResults) {
    }

    /**
     * View of a validated stage artifact.
     *
     * @param stage     stage name
     * @param name      artifact type/name
     * @param path      relative artifact path
     * @param sha256    hex SHA-256 digest
     * @param summary   summary text
     * @param createdAt creation epoch millis
     * @author zhourui
     * @since 2026-12-20
     */
    public record StageArtifactView(String stage,
                                    String name,
                                    String path,
                                    String sha256,
                                    String summary,
                                    long createdAt) {
    }

    /**
     * View of a task unit paired with its latest delegation status.
     *
     * @param unitId         unit ID
     * @param title          unit title
     * @param description    unit prompt/description
     * @param roleMention    role mention name
     * @param dependsOn      upstream unit IDs
     * @param fileScope      allowed file globs
     * @param deniedPaths    denied file globs
     * @param verifyCommands verification commands
     * @param stageIndex     derived DAG stage index
     * @param status         latest delegation status or {@code PENDING}
     * @param delegationId   latest delegation ID
     * @param attemptNo      latest attempt number
     * @param summary        concise outcome summary
     * @param exitCode       optional verification exit code
     * @author zhourui
     * @since 2026-12-20
     */
    public record TaskUnitView(String unitId,
                               String title,
                               String description,
                               String roleMention,
                               List<String> dependsOn,
                               List<String> fileScope,
                               List<String> deniedPaths,
                               List<String> verifyCommands,
                               int stageIndex,
                               String status,
                               String delegationId,
                               int attemptNo,
                               String summary,
                               Integer exitCode) {
    }

    /**
     * Lane repo worktree summary nested inside {@link WorkflowLaneView}.
     *
     * @param serviceId      service ID
     * @param repoPath       main repo path
     * @param baseRef        base branch ref
     * @param branchName     lane integration branch
     * @param worktreePath   disk worktree path
     * @param allocatedPort  offset port
     * @param envFileWritten env file path written
     * @author zhourui
     * @since 2026-12-20
     */
    public record LaneRepoSummary(String serviceId,
                                  String repoPath,
                                  String baseRef,
                                  String branchName,
                                  String worktreePath,
                                  Integer allocatedPort,
                                  String envFileWritten) {
    }

    /**
     * Lane workspace summary nested inside {@link WorkflowPlanDetail}.
     *
     * @param laneId         lane ID
     * @param planId         plan ID
     * @param slot           slot number
     * @param vibeTag        unique vibe-tag
     * @param status         lane status
     * @param allocatedPorts offset port map
     * @param repos          repo summaries
     * @param errorMessage   optional error message
     * @param createdAt      creation epoch millis
     * @param updatedAt      update epoch millis
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowLaneView(String laneId,
                                   String planId,
                                   int slot,
                                   String vibeTag,
                                   String status,
                                   Map<String, Integer> allocatedPorts,
                                   List<LaneRepoSummary> repos,
                                   String errorMessage,
                                   long createdAt,
                                   long updatedAt) {
    }

    /**
     * Summary row returned by {@code GET /api/orchestration/plans}.
     *
     * @param id               plan ID
     * @param title            task title
     * @param workflowState    current workflow state
     * @param hitlPolicy       HITL policy
     * @param executionEngine  always {@code STATE_MACHINE}
     * @param designRequired   whether design is required
     * @param laneId           optional lane ID
     * @param vibeTag          optional lane vibe-tag
     * @param slot             optional lane slot
     * @param conflictWarnings active conflict warnings
     * @param lastErrorSummary last error summary
     * @param createdAt        creation epoch millis
     * @param updatedAt        update epoch millis
     * @param ownerUserId      owner user ID
     * @param sourceSessionId  optional source chat session ID
     * @param parentRunId      optional parent run ID
     * @param clientRequestId  optional idempotency key
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowPlanSummary(String id,
                                      String title,
                                      String workflowState,
                                      String hitlPolicy,
                                      String executionEngine,
                                      boolean designRequired,
                                      String laneId,
                                      String vibeTag,
                                      Integer slot,
                                      List<String> conflictWarnings,
                                      String lastErrorSummary,
                                      long createdAt,
                                      long updatedAt,
                                      String ownerUserId,
                                      String sourceSessionId,
                                      String parentRunId,
                                      String clientRequestId) {
    }

    /**
     * Full detail view returned by {@code GET /api/orchestration/plans/{planId}}.
     *
     * @param id               plan ID
     * @param title            task title
     * @param requirementText  original requirement text
     * @param workspaceRoot    optional workspace root
     * @param targetServices   target services
     * @param workflowState    current workflow state
     * @param hitlPolicy       HITL policy
     * @param executionEngine  always {@code STATE_MACHINE}
     * @param designRequired   whether design is required
     * @param version          optimistic lock version
     * @param clarification    parsed clarification JSON object
     * @param artifacts        stage artifacts
     * @param units            task unit DAG views
     * @param lane             optional lane workspace view
     * @param conflictWarnings conflict warning messages
     * @param availableActions allowed action keys
     * @param retryCounts      retry counters map
     * @param lastErrorCode    last error code
     * @param lastErrorSummary last error summary
     * @param lastEventSeq     latest event sequence
     * @param createdAt        creation epoch millis
     * @param updatedAt        update epoch millis
     * @param ownerUserId      owner user ID
     * @param parentRunId      optional parent run ID
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowPlanDetail(String id,
                                     String title,
                                     String requirementText,
                                     String workspaceRoot,
                                     List<String> targetServices,
                                     String workflowState,
                                     String hitlPolicy,
                                     String executionEngine,
                                     boolean designRequired,
                                     long version,
                                     Object clarification,
                                     List<StageArtifactView> artifacts,
                                     List<TaskUnitView> units,
                                     WorkflowLaneView lane,
                                     List<String> conflictWarnings,
                                     List<String> availableActions,
                                     Map<String, Object> retryCounts,
                                     String lastErrorCode,
                                     String lastErrorSummary,
                                     long lastEventSeq,
                                     long createdAt,
                                     long updatedAt,
                                     String ownerUserId,
                                     String parentRunId) {
    }

    /**
     * List response for {@code GET /api/orchestration/plans}.
     *
     * @param counts four-bucket counts
     * @param items  filtered summary rows
     * @author zhourui
     * @since 2026-12-20
     */
    public record WorkflowPlanListResponse(WorkflowBucketCounts counts, List<WorkflowPlanSummary> items) {
    }
}
