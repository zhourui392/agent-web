package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.LaneRepoSummary;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.StageArtifactView;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.TaskUnitView;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowBucket;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowBucketCounts;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowLaneView;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanDetail;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanListResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanSummary;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxQueryService;
import com.example.agentweb.domain.orchestration.OrchestrationPlanStep;
import com.example.agentweb.domain.orchestration.StageArtifact;
import com.example.agentweb.domain.orchestration.WorkflowState;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Pure read-side SQLite implementation of {@link WorkflowInboxQueryService}.
 * Returns DTO projections only and never hydrates incomplete domain aggregates.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Service
public class SqliteWorkflowInboxQueryService implements WorkflowInboxQueryService {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<StageArtifact>> ARTIFACT_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> ANY_MAP = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Integer>> INT_MAP = new TypeReference<>() {
    };
    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;

    private final JdbcTemplate jdbc;

    /**
     * Constructs the read-side query service.
     *
     * @param jdbc Spring JDBC template bound to SQLite
     */
    public SqliteWorkflowInboxQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public WorkflowPlanListResponse listPlans(String userId, boolean isAdmin, String bucket, int limit, String scope) {
        boolean allScope = isAdmin && "all".equalsIgnoreCase(scope);
        int boundedLimit = clampLimit(limit);
        List<WorkflowPlanSummary> allRows = querySummaries(userId, allScope);
        WorkflowBucketCounts counts = computeCounts(allRows);
        WorkflowBucket targetBucket = parseBucketFilter(bucket);
        List<WorkflowPlanSummary> filtered = new ArrayList<>();
        for (WorkflowPlanSummary row : allRows) {
            if (targetBucket != null && bucketOf(row.workflowState()) != targetBucket) {
                continue;
            }
            filtered.add(row);
            if (filtered.size() >= boundedLimit) {
                break;
            }
        }
        return new WorkflowPlanListResponse(counts, filtered);
    }

    @Override
    public Optional<WorkflowPlanDetail> getPlanDetail(String planId, String userId, boolean isAdmin) {
        List<WorkflowPlanDetail> rows = jdbc.query(
                "SELECT id, parent_run_id, owner_user_id, title, requirement_text, workspace_root, "
                        + "target_services_json, execution_engine, workflow_state, hitl_policy, "
                        + "design_required, lane_id, retry_counts_json, artifacts_json, clarification_json, "
                        + "conflict_warnings_json, last_error_code, last_error_summary, last_event_seq, "
                        + "steps_json, version, created_at, updated_at "
                        + "FROM agent_orchestration_plan WHERE id=? AND execution_engine='STATE_MACHINE'",
                (rs, rowNum) -> mapDetail(rs, userId, isAdmin), planId);
        if (rows.isEmpty() || rows.get(0) == null) {
            return Optional.empty();
        }
        return Optional.of(rows.get(0));
    }

    @Override
    public boolean canAccessPlan(String planId, String userId, boolean isAdmin) {
        return findPlanOwner(planId)
                .map(owner -> isAdmin || owner.equals(userId))
                .orElse(false);
    }

    @Override
    public Optional<String> findPlanOwner(String planId) {
        List<String> owners = jdbc.query(
                "SELECT owner_user_id FROM agent_orchestration_plan "
                        + "WHERE id=? AND execution_engine='STATE_MACHINE'",
                (rs, rowNum) -> rs.getString("owner_user_id"), planId);
        return owners.isEmpty() ? Optional.empty() : Optional.ofNullable(owners.get(0));
    }

    @Override
    public WorkflowBucketCounts countBuckets(String userId, boolean isAdmin, boolean allScope) {
        boolean includeAll = isAdmin && allScope;
        return computeCounts(querySummaries(userId, includeAll));
    }

    private List<WorkflowPlanSummary> querySummaries(String userId, boolean allScope) {
        String sql = "SELECT p.id, p.parent_run_id, p.owner_user_id, p.title, p.execution_engine, "
                + "p.workflow_state, p.hitl_policy, p.design_required, p.lane_id, "
                + "p.client_request_id, p.conflict_warnings_json, p.last_error_summary, p.created_at, p.updated_at, "
                + "l.vibe_tag, l.slot "
                + "FROM agent_orchestration_plan p "
                + "LEFT JOIN lane_workspace l ON p.lane_id = l.lane_id "
                + "WHERE p.execution_engine='STATE_MACHINE' "
                + (allScope ? "" : "AND p.owner_user_id=? ")
                + "ORDER BY p.updated_at DESC";
        if (allScope) {
            return jdbc.query(sql, this::mapSummary);
        }
        return jdbc.query(sql, this::mapSummary, userId);
    }

    private WorkflowPlanSummary mapSummary(ResultSet rs, int rowNum) throws SQLException {
        int rawSlot = rs.getInt("slot");
        Integer slot = rs.wasNull() ? null : rawSlot;
        return new WorkflowPlanSummary(
                rs.getString("id"),
                rs.getString("title"),
                rs.getString("workflow_state"),
                rs.getString("hitl_policy"),
                rs.getString("execution_engine"),
                rs.getInt("design_required") == 1,
                rs.getString("lane_id"),
                rs.getString("vibe_tag"),
                slot,
                readStringList(rs.getString("conflict_warnings_json")),
                rs.getString("last_error_summary"),
                rs.getLong("created_at"),
                rs.getLong("updated_at"),
                rs.getString("owner_user_id"),
                null,
                rs.getString("parent_run_id"),
                rs.getString("client_request_id"));
    }

    private WorkflowPlanDetail mapDetail(ResultSet rs, String userId, boolean isAdmin) throws SQLException {
        String owner = rs.getString("owner_user_id");
        if (!isAdmin && !owner.equals(userId)) {
            return null;
        }
        String planId = rs.getString("id");
        WorkflowState state = parseState(rs.getString("workflow_state"));
        String laneId = rs.getString("lane_id");
        WorkflowLaneView laneView = laneId == null ? null : loadLaneView(laneId);
        List<StageArtifactView> artifacts = readArtifacts(rs.getString("artifacts_json"));
        List<TaskUnitView> units = loadTaskUnits(planId, rs.getString("steps_json"));
        return new WorkflowPlanDetail(
                planId,
                rs.getString("title"),
                rs.getString("requirement_text"),
                rs.getString("workspace_root"),
                readStringList(rs.getString("target_services_json")),
                state == null ? null : state.name(),
                rs.getString("hitl_policy"),
                rs.getString("execution_engine"),
                rs.getInt("design_required") == 1,
                rs.getLong("version"),
                readAnyJson(rs.getString("clarification_json")),
                artifacts,
                units,
                laneView,
                readStringList(rs.getString("conflict_warnings_json")),
                WorkflowInboxModels.availableActionsFor(state),
                readAnyMap(rs.getString("retry_counts_json")),
                rs.getString("last_error_code"),
                rs.getString("last_error_summary"),
                rs.getLong("last_event_seq"),
                rs.getLong("created_at"),
                rs.getLong("updated_at"),
                owner,
                rs.getString("parent_run_id"));
    }

    private WorkflowLaneView loadLaneView(String laneId) {
        List<WorkflowLaneView> rows = jdbc.query(
                "SELECT lane_id, plan_id, slot, vibe_tag, status, allocated_ports_json, "
                        + "error_message, created_at, updated_at FROM lane_workspace WHERE lane_id=?",
                (rs, rowNum) -> new WorkflowLaneView(
                        rs.getString("lane_id"),
                        rs.getString("plan_id"),
                        rs.getInt("slot"),
                        rs.getString("vibe_tag"),
                        rs.getString("status"),
                        readIntMap(rs.getString("allocated_ports_json")),
                        loadLaneRepos(laneId),
                        rs.getString("error_message"),
                        rs.getLong("created_at"),
                        rs.getLong("updated_at")),
                laneId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private List<LaneRepoSummary> loadLaneRepos(String laneId) {
        return jdbc.query(
                "SELECT service_id, repo_path, base_ref, branch_name, worktree_path, "
                        + "allocated_port, env_file_written FROM lane_repo_worktree "
                        + "WHERE lane_id=? ORDER BY service_id ASC",
                (rs, rowNum) -> {
                    int rawPort = rs.getInt("allocated_port");
                    Integer port = rs.wasNull() ? null : rawPort;
                    return new LaneRepoSummary(
                            rs.getString("service_id"),
                            rs.getString("repo_path"),
                            rs.getString("base_ref"),
                            rs.getString("branch_name"),
                            rs.getString("worktree_path"),
                            port,
                            rs.getString("env_file_written"));
                },
                laneId);
    }

    private List<TaskUnitView> loadTaskUnits(String planId, String stepsJson) {
        List<OrchestrationPlanStep> steps = SqliteOrchestrationPlanRepository.readSteps(stepsJson);
        if (steps.isEmpty()) {
            return List.of();
        }
        Map<String, DelegationSnapshot> latestByUnit = loadLatestDelegations(planId);
        List<TaskUnitView> views = new ArrayList<>(steps.size());
        for (OrchestrationPlanStep step : steps) {
            DelegationSnapshot snap = latestByUnit.get(step.getStepId());
            views.add(new TaskUnitView(
                    step.getStepId(),
                    step.getTitle(),
                    step.getDescription(),
                    step.getRoleMention(),
                    step.getDependsOn(),
                    step.getFileScope(),
                    step.getDeniedPaths(),
                    List.of(),
                    step.getStageIndex(),
                    snap == null ? "PENDING" : snap.status(),
                    snap == null ? null : snap.delegationId(),
                    snap == null ? 0 : snap.attemptNo(),
                    snap == null ? null : snap.summary(),
                    null));
        }
        return views;
    }

    private Map<String, DelegationSnapshot> loadLatestDelegations(String planId) {
        Map<String, DelegationSnapshot> map = new LinkedHashMap<>();
        jdbc.query(
                "SELECT id, unit_id, status, attempt_no, public_error "
                        + "FROM agent_delegation WHERE plan_id=? AND unit_id IS NOT NULL "
                        + "ORDER BY attempt_no ASC, sequence_no ASC",
                rs -> {
                    String unitId = rs.getString("unit_id");
                    map.put(unitId, new DelegationSnapshot(
                            rs.getString("id"),
                            rs.getString("status"),
                            rs.getInt("attempt_no"),
                            rs.getString("public_error")));
                },
                planId);
        return map;
    }

    private static WorkflowBucketCounts computeCounts(List<WorkflowPlanSummary> rows) {
        long action = 0;
        long running = 0;
        long review = 0;
        long archived = 0;
        for (WorkflowPlanSummary row : rows) {
            switch (bucketOf(row.workflowState())) {
                case ACTION_REQUIRED -> action++;
                case RUNNING -> running++;
                case REVIEW -> review++;
                case ARCHIVED -> archived++;
                default -> archived++;
            }
        }
        return new WorkflowBucketCounts(action, running, review, archived);
    }

    private static WorkflowBucket bucketOf(String rawState) {
        return WorkflowInboxModels.bucketFor(parseState(rawState));
    }

    private static WorkflowBucket parseBucketFilter(String raw) {
        if (raw == null || raw.isBlank() || "ALL".equalsIgnoreCase(raw.trim())) {
            return null;
        }
        try {
            return WorkflowBucket.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unsupported bucket filter: " + raw);
        }
    }

    private static WorkflowState parseState(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return WorkflowState.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static int clampLimit(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    private static List<StageArtifactView> readArtifacts(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<StageArtifact> raw = MAPPER.readValue(json, ARTIFACT_LIST);
            return raw.stream()
                    .map(a -> new StageArtifactView(a.stagePhase(), a.artifactType(),
                            a.relativePath(), a.sha256(), a.summary(),
                            a.createdAt() == null ? 0L : a.createdAt().toEpochMilli()))
                    .toList();
        } catch (IOException ex) {
            return List.of();
        }
    }

    private static List<String> readStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> list = MAPPER.readValue(json, STRING_LIST);
            return list == null ? List.of() : list;
        } catch (IOException ex) {
            return List.of();
        }
    }

    private static Object readAnyJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, Object.class);
        } catch (IOException ex) {
            return null;
        }
    }

    private static Map<String, Object> readAnyMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> map = MAPPER.readValue(json, ANY_MAP);
            return map == null ? Map.of() : map;
        } catch (IOException ex) {
            return Map.of();
        }
    }

    private static Map<String, Integer> readIntMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Integer> map = MAPPER.readValue(json, INT_MAP);
            return map == null ? Map.of() : map;
        } catch (IOException ex) {
            return Map.of();
        }
    }

    /**
     * Compact projection of a task unit's latest delegation row.
     *
     * @param delegationId delegation ID
     * @param status       delegation status
     * @param attemptNo    attempt number
     * @param summary      optional error/outcome summary
     * @author zhourui
     * @since 2026-12-20
     */
    private record DelegationSnapshot(String delegationId, String status, int attemptNo, String summary) {
    }
}
