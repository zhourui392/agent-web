package com.example.agentweb.app.orchestration;

import java.util.List;
import java.util.Map;

/**
 * Read-side query contract for orchestration observability metrics and multi-runtime
 * comparisons (Codex vs Antigravity).
 *
 * <p>Kept under {@code app.orchestration} rather than {@code app..port..} to comply with
 * the repository boundary rules.</p>
 *
 * @author zhourui
 * @since 2026-12-20
 */
public interface OrchestrationMetricsQueryService {

    /**
     * Computes aggregated orchestration metrics matching the given optional filter.
     *
     * @param filter optional time-range, workspace-mode, and runtime filters
     * @return overview projection containing KPIs, runtime comparison, trends, and failures
     */
    OrchestrationMetricsOverview overview(Filter filter);

    /**
     * Filter criteria for orchestration metrics queries.
     *
     * @param createdAfter  optional inclusive lower bound (epoch millis)
     * @param createdBefore optional exclusive upper bound (epoch millis)
     * @param workspaceMode optional workspace mode ({@code READ_ONLY} or {@code ISOLATED_WRITE})
     * @param agentType     optional runtime filter ({@code CODEX} or {@code ANTIGRAVITY})
     * @since 2026-12-20
     */
    record Filter(
            Long createdAfter,
            Long createdBefore,
            String workspaceMode,
            String agentType) {

        /**
         * Returns an empty filter matching all persisted delegations and plans.
         *
         * @return unfiltered criteria instance
         */
        public static Filter empty() {
            return new Filter(null, null, null, null);
        }
    }

    /**
     * Aggregated orchestration observability overview payload.
     *
     * @param totalDelegations        total matching delegation records
     * @param terminalDelegations     delegations in terminal status
     * @param activeDelegations       delegations still executing or pending
     * @param succeededCount          succeeded delegation count
     * @param failedCount             failed delegation count
     * @param cancelledCount          cancelled delegation count
     * @param interruptedCount        interrupted delegation count
     * @param successRate             succeeded / terminal (0.0 when no terminal records)
     * @param retryTotalCount         auto-retry plus manual-retry delegation count
     * @param autoRetryCount          delegations with {@code auto-retry:} request prefix
     * @param manualRetryCount        delegations with {@code manual-retry:} request prefix
     * @param autoDispatchedCount     delegations with {@code auto:} request prefix
     * @param verificationCheckedCount delegations containing a verification gate result
     * @param verificationPassedCount delegations whose verification gate passed
     * @param verificationPassRate    passed / checked (0.0 when none checked)
     * @param scopeViolationCount     delegations recording at least one scope violation
     * @param mergeConflictCount      delegations with merge conflicts or {@code CONFLICT} status
     * @param avgDurationMs           mean execution duration in milliseconds (nullable)
     * @param p50DurationMs           median execution duration in milliseconds (nullable)
     * @param p95DurationMs           95th-percentile execution duration in milliseconds (nullable)
     * @param runtimeComparison       per-runtime performance comparison rows
     * @param roleBreakdown           per-role performance breakdown rows
     * @param dailyTrend              daily delegation counts (latest 90 days)
     * @param failureByCode           counts grouped by failure code
     * @param planApprovalBreakdown   counts grouped by plan approval status
     * @param recentFailures          most recent failed/interrupted delegations (up to 20)
     * @since 2026-12-20
     */
    record OrchestrationMetricsOverview(
            long totalDelegations,
            long terminalDelegations,
            long activeDelegations,
            long succeededCount,
            long failedCount,
            long cancelledCount,
            long interruptedCount,
            double successRate,
            long retryTotalCount,
            long autoRetryCount,
            long manualRetryCount,
            long autoDispatchedCount,
            long verificationCheckedCount,
            long verificationPassedCount,
            double verificationPassRate,
            long scopeViolationCount,
            long mergeConflictCount,
            Long avgDurationMs,
            Long p50DurationMs,
            Long p95DurationMs,
            List<RuntimeComparisonRow> runtimeComparison,
            List<RolePerformanceRow> roleBreakdown,
            List<DailyTrendRow> dailyTrend,
            Map<String, Long> failureByCode,
            Map<String, Long> planApprovalBreakdown,
            List<RecentFailureRow> recentFailures) {
    }

    /**
     * Performance comparison metrics grouped by runtime agent type.
     *
     * @param agentType               runtime identifier (e.g. {@code CODEX}, {@code ANTIGRAVITY})
     * @param totalCount              total delegations on this runtime
     * @param terminalCount           terminal delegations on this runtime
     * @param succeededCount          succeeded delegations
     * @param failedCount             failed delegations
     * @param cancelledCount          cancelled delegations
     * @param interruptedCount        interrupted delegations
     * @param successRate             succeeded / terminal
     * @param avgDurationMs           mean execution duration in milliseconds (nullable)
     * @param p50DurationMs           P50 execution duration in milliseconds (nullable)
     * @param p95DurationMs           P95 execution duration in milliseconds (nullable)
     * @param verificationCheckedCount delegations with verification gate outcome
     * @param verificationPassedCount delegations passing verification gate
     * @param verificationPassRate    passed / checked
     * @param retryCount              auto-retry plus manual-retry count
     * @param scopeViolationCount     delegations with scope violations
     * @param mergeConflictCount      delegations with merge conflicts
     * @since 2026-12-20
     */
    record RuntimeComparisonRow(
            String agentType,
            long totalCount,
            long terminalCount,
            long succeededCount,
            long failedCount,
            long cancelledCount,
            long interruptedCount,
            double successRate,
            Long avgDurationMs,
            Long p50DurationMs,
            Long p95DurationMs,
            long verificationCheckedCount,
            long verificationPassedCount,
            double verificationPassRate,
            long retryCount,
            long scopeViolationCount,
            long mergeConflictCount) {
    }

    /**
     * Aggregated performance row grouped by role mention and runtime.
     *
     * @param roleMention             role mention name (fallback {@code unknown})
     * @param displayName             human-readable role display name
     * @param agentType               runtime identifier
     * @param totalCount              total delegations
     * @param succeededCount          succeeded delegations
     * @param failedCount             failed delegations
     * @param successRate             succeeded / terminal
     * @param avgDurationMs           mean duration in milliseconds (nullable)
     * @param verificationCheckedCount verification checks recorded
     * @param verificationPassedCount verification checks passed
     * @param scopeViolationCount     delegations with scope violations
     * @since 2026-12-20
     */
    record RolePerformanceRow(
            String roleMention,
            String displayName,
            String agentType,
            long totalCount,
            long succeededCount,
            long failedCount,
            double successRate,
            Long avgDurationMs,
            long verificationCheckedCount,
            long verificationPassedCount,
            long scopeViolationCount) {
    }

    /**
     * Daily orchestration delegation trend bucket.
     *
     * @param date             ISO local date ({@code YYYY-MM-DD})
     * @param totalCount       total delegations created on this day
     * @param succeededCount   succeeded delegations
     * @param failedCount      failed or interrupted delegations
     * @param codexCount       delegations executed on {@code CODEX}
     * @param antigravityCount delegations executed on {@code ANTIGRAVITY}
     * @since 2026-12-20
     */
    record DailyTrendRow(
            String date,
            long totalCount,
            long succeededCount,
            long failedCount,
            long codexCount,
            long antigravityCount) {
    }

    /**
     * Recent failed or interrupted delegation summary for troubleshooting.
     *
     * @param delegationId delegation identifier
     * @param parentRunId  parent chat run identifier
     * @param sessionId    parent chat session identifier (nullable if detached)
     * @param roleMention  role mention name
     * @param agentType    runtime identifier
     * @param status       terminal status ({@code FAILED} or {@code INTERRUPTED})
     * @param failureCode  failure code (nullable)
     * @param publicError  safe user-facing error summary (nullable)
     * @param createdAt    creation timestamp in epoch millis
     * @param durationMs   execution duration in milliseconds (nullable)
     * @since 2026-12-20
     */
    record RecentFailureRow(
            String delegationId,
            String parentRunId,
            String sessionId,
            String roleMention,
            String agentType,
            String status,
            String failureCode,
            String publicError,
            long createdAt,
            Long durationMs) {
    }
}
