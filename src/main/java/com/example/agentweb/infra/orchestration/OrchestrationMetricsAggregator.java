package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.DailyTrendRow;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.OrchestrationMetricsOverview;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.RecentFailureRow;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.RolePerformanceRow;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.RuntimeComparisonRow;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Pure in-memory aggregator computing orchestration KPIs, runtime comparisons,
 * role breakdowns, daily trends, and recent failures from decoded delegation records.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public final class OrchestrationMetricsAggregator {

    private static final String RUNTIME_CODEX = "CODEX";
    private static final String RUNTIME_ANTIGRAVITY = "ANTIGRAVITY";
    private static final String PREFIX_AUTO_RETRY = "auto-retry:";
    private static final String PREFIX_MANUAL_RETRY = "manual-retry:";
    private static final String PREFIX_AUTO_DISPATCH = "auto:";
    private static final String STATUS_SUCCEEDED = "SUCCEEDED";
    private static final String STATUS_FAILED = "FAILED";
    private static final String STATUS_CANCELLED = "CANCELLED";
    private static final String STATUS_INTERRUPTED = "INTERRUPTED";
    private static final String INTEGRATION_CONFLICT = "CONFLICT";
    private static final Set<String> TERMINAL_STATUSES =
            Set.of(STATUS_SUCCEEDED, STATUS_FAILED, STATUS_CANCELLED, STATUS_INTERRUPTED);
    private static final int MAX_DAILY_TREND_DAYS = 90;
    private static final int MAX_RECENT_FAILURES = 20;
    private static final double P50_QUANTILE = 0.50;
    private static final double P95_QUANTILE = 0.95;
    private static final double RATE_PRECISION = 10_000.0;
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE;

    private OrchestrationMetricsAggregator() {
    }

    /**
     * Aggregates decoded delegation samples and plan approval counts into an overview DTO.
     *
     * @param samples               decoded delegation samples
     * @param planApprovalBreakdown plan approval status counts
     * @param zoneId                time zone used for daily trend bucketing
     * @return computed orchestration metrics overview
     */
    public static OrchestrationMetricsOverview aggregate(List<DelegationSample> samples,
                                                         Map<String, Long> planApprovalBreakdown,
                                                         ZoneId zoneId) {
        AggregationContext ctx = new AggregationContext(zoneId);
        for (DelegationSample sample : samples) {
            ctx.record(sample);
        }
        DurationStats durations = ctx.overall.durationStats();
        return new OrchestrationMetricsOverview(
                ctx.overall.total,
                ctx.overall.terminal,
                ctx.overall.total - ctx.overall.terminal,
                ctx.overall.succeeded,
                ctx.overall.failed,
                ctx.overall.cancelled,
                ctx.overall.interrupted,
                roundRate(ctx.overall.succeeded, ctx.overall.terminal),
                ctx.autoRetry + ctx.manualRetry,
                ctx.autoRetry,
                ctx.manualRetry,
                ctx.autoDispatched,
                ctx.overall.verificationChecked,
                ctx.overall.verificationPassed,
                roundRate(ctx.overall.verificationPassed, ctx.overall.verificationChecked),
                ctx.overall.scopeViolations,
                ctx.overall.mergeConflicts,
                durations.avg(),
                durations.p50(),
                durations.p95(),
                buildRuntimeRows(ctx.byRuntime),
                buildRoleRows(ctx.byRole),
                buildDailyTrend(ctx.byDay),
                sortByValueDesc(ctx.failureByCode),
                planApprovalBreakdown == null ? Map.of() : Collections.unmodifiableMap(planApprovalBreakdown),
                buildRecentFailures(ctx.failures));
    }

    /**
     * Computes nearest-rank percentile on a list of duration samples.
     *
     * @param sortedValues ascending sorted duration list
     * @param quantile     target quantile between 0 and 1
     * @return percentile value, or {@code null} when list is empty
     */
    static Long percentile(List<Long> sortedValues, double quantile) {
        if (sortedValues.isEmpty()) {
            return null;
        }
        int index = (int) Math.ceil(quantile * sortedValues.size()) - 1;
        int bounded = Math.max(0, Math.min(index, sortedValues.size() - 1));
        return sortedValues.get(bounded);
    }

    private static List<RuntimeComparisonRow> buildRuntimeRows(Map<String, Accumulator> byRuntime) {
        List<Map.Entry<String, Accumulator>> entries = new ArrayList<>(byRuntime.entrySet());
        entries.sort(Comparator.comparingInt((Map.Entry<String, Accumulator> e) -> runtimeSortRank(e.getKey()))
                .thenComparing(Map.Entry::getKey));
        List<RuntimeComparisonRow> rows = new ArrayList<>(entries.size());
        for (Map.Entry<String, Accumulator> entry : entries) {
            Accumulator acc = entry.getValue();
            DurationStats stats = acc.durationStats();
            rows.add(new RuntimeComparisonRow(
                    entry.getKey(),
                    acc.total,
                    acc.terminal,
                    acc.succeeded,
                    acc.failed,
                    acc.cancelled,
                    acc.interrupted,
                    roundRate(acc.succeeded, acc.terminal),
                    stats.avg(),
                    stats.p50(),
                    stats.p95(),
                    acc.verificationChecked,
                    acc.verificationPassed,
                    roundRate(acc.verificationPassed, acc.verificationChecked),
                    acc.retries,
                    acc.scopeViolations,
                    acc.mergeConflicts));
        }
        return rows;
    }

    private static List<RolePerformanceRow> buildRoleRows(Map<RoleKey, Accumulator> byRole) {
        List<Map.Entry<RoleKey, Accumulator>> entries = new ArrayList<>(byRole.entrySet());
        entries.sort(Comparator.comparingLong((Map.Entry<RoleKey, Accumulator> e) -> e.getValue().total).reversed()
                .thenComparing(e -> e.getKey().roleMention()));
        List<RolePerformanceRow> rows = new ArrayList<>(entries.size());
        for (Map.Entry<RoleKey, Accumulator> entry : entries) {
            RoleKey key = entry.getKey();
            Accumulator acc = entry.getValue();
            DurationStats stats = acc.durationStats();
            rows.add(new RolePerformanceRow(
                    key.roleMention(),
                    key.displayName(),
                    key.agentType(),
                    acc.total,
                    acc.succeeded,
                    acc.failed,
                    roundRate(acc.succeeded, acc.terminal),
                    stats.avg(),
                    acc.verificationChecked,
                    acc.verificationPassed,
                    acc.scopeViolations));
        }
        return rows;
    }

    private static List<DailyTrendRow> buildDailyTrend(Map<String, DailyBucket> byDay) {
        List<DailyBucket> buckets = new ArrayList<>(byDay.values());
        int fromIndex = Math.max(0, buckets.size() - MAX_DAILY_TREND_DAYS);
        List<DailyTrendRow> rows = new ArrayList<>(buckets.size() - fromIndex);
        for (int i = fromIndex; i < buckets.size(); i++) {
            DailyBucket bucket = buckets.get(i);
            rows.add(new DailyTrendRow(
                    bucket.date,
                    bucket.total,
                    bucket.succeeded,
                    bucket.failed,
                    bucket.codex,
                    bucket.antigravity));
        }
        return rows;
    }

    private static List<RecentFailureRow> buildRecentFailures(List<DelegationSample> failures) {
        failures.sort(Comparator.comparingLong(DelegationSample::createdAt).reversed());
        int limit = Math.min(failures.size(), MAX_RECENT_FAILURES);
        List<RecentFailureRow> rows = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            DelegationSample sample = failures.get(i);
            rows.add(new RecentFailureRow(
                    sample.delegationId(),
                    sample.parentRunId(),
                    sample.sessionId(),
                    sample.roleMention(),
                    sample.agentType(),
                    sample.status(),
                    sample.failureCode(),
                    sample.publicError(),
                    sample.createdAt(),
                    sample.durationMs()));
        }
        return rows;
    }

    private static int runtimeSortRank(String agentType) {
        if (RUNTIME_CODEX.equalsIgnoreCase(agentType)) {
            return 0;
        }
        if (RUNTIME_ANTIGRAVITY.equalsIgnoreCase(agentType)) {
            return 1;
        }
        return 2;
    }

    private static Map<String, Long> sortByValueDesc(Map<String, Long> counts) {
        List<Map.Entry<String, Long>> entries = new ArrayList<>(counts.entrySet());
        entries.sort(Comparator.comparingLong((Map.Entry<String, Long> e) -> e.getValue()).reversed()
                .thenComparing(Map.Entry::getKey));
        Map<String, Long> ordered = new LinkedHashMap<>();
        for (Map.Entry<String, Long> entry : entries) {
            ordered.put(entry.getKey(), entry.getValue());
        }
        return Collections.unmodifiableMap(ordered);
    }

    private static double roundRate(long numerator, long denominator) {
        if (denominator <= 0L) {
            return 0.0;
        }
        return Math.round((numerator / (double) denominator) * RATE_PRECISION) / RATE_PRECISION;
    }

    private static boolean startsWithIgnoreCase(String value, String prefix) {
        return value != null && value.toLowerCase(Locale.ROOT).startsWith(prefix);
    }

    private static boolean isRetryRequest(String requestId) {
        return startsWithIgnoreCase(requestId, PREFIX_AUTO_RETRY)
                || startsWithIgnoreCase(requestId, PREFIX_MANUAL_RETRY);
    }

    private static boolean isFailureStatus(String status) {
        return STATUS_FAILED.equals(status) || STATUS_INTERRUPTED.equals(status);
    }

    /**
     * Decoded delegation record consumed by {@link OrchestrationMetricsAggregator}.
     *
     * @param delegationId       delegation identifier
     * @param parentRunId        parent chat run identifier
     * @param sessionId          parent chat session identifier (nullable)
     * @param roleMention        role mention name
     * @param displayName        role display name
     * @param agentType          runtime identifier
     * @param workspaceMode      workspace mode
     * @param status             delegation status
     * @param clientRequestId    client request id used for retry/auto-dispatch tagging
     * @param failureCode        failure code (nullable)
     * @param publicError        public error summary (nullable)
     * @param integrationStatus  integration status
     * @param hasScopeViolation  whether scope violations were recorded
     * @param hasMergeConflict   whether merge conflict log exists
     * @param verificationPassed {@code null} when unchecked, otherwise pass/fail boolean
     * @param createdAt          creation epoch millis
     * @param durationMs         elapsed execution duration in millis (nullable)
     * @since 2026-12-20
     */
    public record DelegationSample(
            String delegationId,
            String parentRunId,
            String sessionId,
            String roleMention,
            String displayName,
            String agentType,
            String workspaceMode,
            String status,
            String clientRequestId,
            String failureCode,
            String publicError,
            String integrationStatus,
            boolean hasScopeViolation,
            boolean hasMergeConflict,
            Boolean verificationPassed,
            long createdAt,
            Long durationMs) {
    }

    /**
     * Mutable aggregation accumulator bundle for a single overview pass.
     *
     * @since 2026-12-20
     */
    private static final class AggregationContext {
        private final ZoneId zoneId;
        private final Accumulator overall = new Accumulator();
        private final Map<String, Accumulator> byRuntime = new LinkedHashMap<>();
        private final Map<RoleKey, Accumulator> byRole = new LinkedHashMap<>();
        private final Map<String, DailyBucket> byDay = new TreeMap<>();
        private final Map<String, Long> failureByCode = new LinkedHashMap<>();
        private final List<DelegationSample> failures = new ArrayList<>();
        private long autoRetry;
        private long manualRetry;
        private long autoDispatched;

        private AggregationContext(ZoneId zoneId) {
            this.zoneId = zoneId;
        }

        private void record(DelegationSample sample) {
            overall.accept(sample);
            byRuntime.computeIfAbsent(sample.agentType(), ignored -> new Accumulator()).accept(sample);
            RoleKey roleKey = new RoleKey(sample.roleMention(), sample.displayName(), sample.agentType());
            byRole.computeIfAbsent(roleKey, ignored -> new Accumulator()).accept(sample);
            String day = DATE_FORMAT.format(Instant.ofEpochMilli(sample.createdAt()).atZone(zoneId).toLocalDate());
            byDay.computeIfAbsent(day, DailyBucket::new).accept(sample);

            String requestId = sample.clientRequestId();
            autoRetry += startsWithIgnoreCase(requestId, PREFIX_AUTO_RETRY) ? 1 : 0;
            manualRetry += startsWithIgnoreCase(requestId, PREFIX_MANUAL_RETRY) ? 1 : 0;
            autoDispatched += startsWithIgnoreCase(requestId, PREFIX_AUTO_DISPATCH) ? 1 : 0;

            if (isFailureStatus(sample.status())) {
                failures.add(sample);
                String code = sample.failureCode() == null || sample.failureCode().isBlank()
                        ? sample.status() : sample.failureCode();
                failureByCode.merge(code, 1L, Long::sum);
            }
        }
    }

    /**
     * Grouping key for role breakdown metrics.
     *
     * @param roleMention role mention name
     * @param displayName role display name
     * @param agentType   runtime identifier
     * @since 2026-12-20
     */
    private record RoleKey(String roleMention, String displayName, String agentType) {
    }

    /**
     * Summary duration statistics bundle.
     *
     * @param avg mean duration in milliseconds
     * @param p50 median duration in milliseconds
     * @param p95 95th-percentile duration in milliseconds
     * @since 2026-12-20
     */
    private record DurationStats(Long avg, Long p50, Long p95) {
    }

    /**
     * Mutable counter bucket shared across overall, runtime, and role aggregates.
     *
     * @since 2026-12-20
     */
    private static final class Accumulator {
        private long total;
        private long terminal;
        private long succeeded;
        private long failed;
        private long cancelled;
        private long interrupted;
        private long verificationChecked;
        private long verificationPassed;
        private long retries;
        private long scopeViolations;
        private long mergeConflicts;
        private final List<Long> durations = new ArrayList<>();

        private void accept(DelegationSample sample) {
            total++;
            if (TERMINAL_STATUSES.contains(sample.status())) {
                terminal++;
            }
            recordStatus(sample.status());
            if (sample.verificationPassed() != null) {
                verificationChecked++;
                verificationPassed += Boolean.TRUE.equals(sample.verificationPassed()) ? 1 : 0;
            }
            retries += isRetryRequest(sample.clientRequestId()) ? 1 : 0;
            scopeViolations += sample.hasScopeViolation() ? 1 : 0;
            if (sample.hasMergeConflict() || INTEGRATION_CONFLICT.equals(sample.integrationStatus())) {
                mergeConflicts++;
            }
            if (sample.durationMs() != null && sample.durationMs() >= 0L) {
                durations.add(sample.durationMs());
            }
        }

        private void recordStatus(String status) {
            switch (status) {
                case STATUS_SUCCEEDED -> succeeded++;
                case STATUS_FAILED -> failed++;
                case STATUS_CANCELLED -> cancelled++;
                case STATUS_INTERRUPTED -> interrupted++;
                default -> {
                    // non-terminal status
                }
            }
        }

        private DurationStats durationStats() {
            if (durations.isEmpty()) {
                return new DurationStats(null, null, null);
            }
            List<Long> sorted = new ArrayList<>(durations);
            Collections.sort(sorted);
            long sum = 0L;
            for (Long value : sorted) {
                sum += value;
            }
            long avg = Math.round(sum / (double) sorted.size());
            return new DurationStats(avg, percentile(sorted, P50_QUANTILE), percentile(sorted, P95_QUANTILE));
        }
    }

    /**
     * Mutable bucket counting daily delegation activity by outcome and runtime.
     *
     * @since 2026-12-20
     */
    private static final class DailyBucket {
        private final String date;
        private long total;
        private long succeeded;
        private long failed;
        private long codex;
        private long antigravity;

        private DailyBucket(String date) {
            this.date = date;
        }

        private void accept(DelegationSample sample) {
            total++;
            if (STATUS_SUCCEEDED.equals(sample.status())) {
                succeeded++;
            } else if (isFailureStatus(sample.status())) {
                failed++;
            }
            if (RUNTIME_CODEX.equalsIgnoreCase(sample.agentType())) {
                codex++;
            } else if (RUNTIME_ANTIGRAVITY.equalsIgnoreCase(sample.agentType())) {
                antigravity++;
            }
        }
    }
}
