package com.example.agentweb.app.orchestration.inbox;

import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowBucketCounts;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanDetail;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanListResponse;

import java.util.Optional;

/**
 * Read-side CQRS query service for state-machine orchestration plans and four-bucket inbox views.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public interface WorkflowInboxQueryService {

    /**
     * Lists {@code STATE_MACHINE} plans filtered by bucket and caller scope alongside four-bucket counts.
     *
     * @param userId  caller user ID
     * @param isAdmin whether caller has ADMIN role
     * @param bucket  {@code ALL}/{@code ACTION_REQUIRED}/{@code RUNNING}/{@code REVIEW}/{@code ARCHIVED}
     * @param limit   max items (clamped to 1..200)
     * @param scope   {@code mine} or {@code all} (ADMIN only)
     * @return bucket counts and summary rows
     */
    WorkflowPlanListResponse listPlans(String userId, boolean isAdmin, String bucket, int limit, String scope);

    /**
     * Loads full detail view for a plan if accessible to the caller.
     *
     * @param planId  plan ID
     * @param userId  caller user ID
     * @param isAdmin whether caller has ADMIN role
     * @return plan detail if present and accessible
     */
    Optional<WorkflowPlanDetail> getPlanDetail(String planId, String userId, boolean isAdmin);

    /**
     * Checks whether the caller may access or stream events for {@code planId}.
     *
     * @param planId  plan ID
     * @param userId  caller user ID
     * @param isAdmin whether caller has ADMIN role
     * @return {@code true} when plan exists and caller is owner or ADMIN
     */
    boolean canAccessPlan(String planId, String userId, boolean isAdmin);

    /**
     * Looks up the owner user ID of a {@code STATE_MACHINE} plan for per-user inbox event routing.
     *
     * @param planId plan ID
     * @return owner user ID if present
     */
    Optional<String> findPlanOwner(String planId);

    /**
     * Computes four-bucket counts for the given user scope.
     *
     * @param userId   caller user ID
     * @param isAdmin  whether caller has ADMIN role
     * @param allScope whether to count across all users (honored only for ADMIN)
     * @return bucket counts
     */
    WorkflowBucketCounts countBuckets(String userId, boolean isAdmin, boolean allScope);
}
