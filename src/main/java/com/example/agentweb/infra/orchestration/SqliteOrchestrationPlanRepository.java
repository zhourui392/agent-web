package com.example.agentweb.infra.orchestration;

import com.example.agentweb.domain.mode.OrchestrationPolicy.PlanExecutionMode;
import com.example.agentweb.domain.orchestration.ExecutionEngineMode;
import com.example.agentweb.domain.orchestration.HitlPolicy;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanRepository;
import com.example.agentweb.domain.orchestration.OrchestrationPlanStep;
import com.example.agentweb.domain.orchestration.PlanApprovalStatus;
import com.example.agentweb.domain.orchestration.PlanStepCheckpoint;
import com.example.agentweb.domain.orchestration.StageArtifact;
import com.example.agentweb.domain.orchestration.WorkflowRetryCounters;
import com.example.agentweb.domain.orchestration.WorkflowState;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SQLite JDBC repository for {@link OrchestrationPlan} aggregates covering both
 * {@code LEGACY_MCP} and {@code STATE_MACHINE} execution engines.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Repository
public class SqliteOrchestrationPlanRepository implements OrchestrationPlanRepository {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final TypeReference<List<OrchestrationPlanStep>> STEPS_TYPE = new TypeReference<>() { };
    private static final TypeReference<Map<String, PlanStepCheckpoint>> CHECKPOINTS_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<String>> STRINGS_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<StageArtifact>> ARTIFACTS_TYPE = new TypeReference<>() { };
    private static final String COLUMNS =
            "id, parent_run_id, owner_user_id, title, requirement_text, workspace_root, "
                    + "target_services_json, execution_engine, workflow_state, hitl_policy, "
                    + "design_required, lane_id, client_request_id, retry_counts_json, "
                    + "artifacts_json, clarification_json, conflict_warnings_json, "
                    + "last_error_code, last_error_summary, last_event_seq, "
                    + "revision, summary, approval_mode, approval_status, approval_comment, "
                    + "steps_json, step_checkpoints_json, version, created_at, updated_at, decided_at";
    private static final String INSERT_SQL = "INSERT INTO agent_orchestration_plan (" + COLUMNS + ") VALUES ("
            + "?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
    private static final String UPDATE_SQL =
            "UPDATE agent_orchestration_plan SET workflow_state=?, design_required=?, lane_id=?, "
                    + "retry_counts_json=?, artifacts_json=?, clarification_json=?, conflict_warnings_json=?, "
                    + "last_error_code=?, last_error_summary=?, revision=?, summary=?, approval_mode=?, "
                    + "approval_status=?, approval_comment=?, steps_json=?, step_checkpoints_json=?, "
                    + "version=?, updated_at=?, decided_at=? WHERE id=? AND version=?";

    private final JdbcTemplate jdbc;

    /**
     * Constructs the SQLite orchestration plan repository.
     *
     * @param jdbc Spring JDBC template bound to SQLite
     */
    public SqliteOrchestrationPlanRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(OrchestrationPlan plan) {
        jdbc.update(INSERT_SQL,
                plan.getId(), plan.getParentRunId(), plan.getOwnerUserId(),
                plan.getTitle(), plan.getRequirementText(), plan.getWorkspaceRoot(),
                writeJson(plan.getTargetServices(), "[]"), plan.getExecutionEngine().name(),
                enumName(plan.getWorkflowState()), plan.getHitlPolicy().name(),
                plan.isDesignRequired() ? 1 : 0, plan.getLaneId(), plan.getClientRequestId(),
                writeJson(plan.getRetryCounts(), "{}"), writeJson(plan.getArtifacts(), "[]"),
                plan.getClarificationJson(), writeJson(plan.getConflictWarnings(), "[]"),
                plan.getLastErrorCode(), plan.getLastErrorSummary(), plan.getLastEventSeq(),
                plan.getRevision(), plan.getSummary(), plan.getApprovalMode().name(),
                plan.getApprovalStatus().name(), plan.getApprovalComment(),
                writeSteps(plan.getSteps()), writeCheckpoints(plan.getStepCheckpoints()),
                plan.getVersion(), plan.getCreatedAt().toEpochMilli(),
                plan.getUpdatedAt().toEpochMilli(), millis(plan.getDecidedAt()));
    }

    @Override
    public void update(OrchestrationPlan plan) {
        long expectedVersion = plan.getLoadedVersion();
        int rows = jdbc.update(UPDATE_SQL,
                enumName(plan.getWorkflowState()), plan.isDesignRequired() ? 1 : 0,
                plan.getLaneId(), writeJson(plan.getRetryCounts(), "{}"),
                writeJson(plan.getArtifacts(), "[]"), plan.getClarificationJson(),
                writeJson(plan.getConflictWarnings(), "[]"), plan.getLastErrorCode(),
                plan.getLastErrorSummary(), plan.getRevision(), plan.getSummary(),
                plan.getApprovalMode().name(), plan.getApprovalStatus().name(),
                plan.getApprovalComment(), writeSteps(plan.getSteps()),
                writeCheckpoints(plan.getStepCheckpoints()), plan.getVersion(),
                plan.getUpdatedAt().toEpochMilli(), millis(plan.getDecidedAt()),
                plan.getId(), expectedVersion);
        if (rows != 1) {
            throw new IllegalStateException("Stale agent_orchestration_plan version: " + plan.getId());
        }
        plan.markPersisted();
    }

    @Override
    public Optional<OrchestrationPlan> findByParentRunId(String parentRunId) {
        List<OrchestrationPlan> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM agent_orchestration_plan WHERE parent_run_id=?",
                this::mapPlan, parentRunId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public Optional<OrchestrationPlan> findById(String id) {
        List<OrchestrationPlan> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM agent_orchestration_plan WHERE id=?",
                this::mapPlan, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public Optional<OrchestrationPlan> findByOwnerAndClientRequestId(String ownerUserId, String clientRequestId) {
        List<OrchestrationPlan> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM agent_orchestration_plan "
                        + "WHERE owner_user_id=? AND client_request_id=?",
                this::mapPlan, ownerUserId, clientRequestId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<OrchestrationPlan> findNonTerminalStateMachinePlans() {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM agent_orchestration_plan "
                        + "WHERE execution_engine='STATE_MACHINE' "
                        + "AND workflow_state NOT IN ('COMPLETED','CANCELLED','FAILED') "
                        + "ORDER BY updated_at ASC",
                this::mapPlan);
    }

    /**
     * Serializes plan steps to JSON for storage and read-side queries.
     *
     * @param steps validated plan steps
     * @return JSON array string
     */
    static String writeSteps(List<OrchestrationPlanStep> steps) {
        return writeJson(steps == null ? List.of() : steps, "[]");
    }

    /**
     * Deserializes stored plan steps JSON.
     *
     * @param json stored JSON array string
     * @return immutable step list
     */
    static List<OrchestrationPlanStep> readSteps(String json) {
        return readList(json, STEPS_TYPE);
    }

    /**
     * Serializes step-level checkpoints to JSON for storage.
     *
     * @param checkpoints checkpoint map
     * @return JSON string, or {@code null} when empty
     */
    static String writeCheckpoints(Map<String, PlanStepCheckpoint> checkpoints) {
        if (checkpoints == null || checkpoints.isEmpty()) {
            return null;
        }
        return writeJson(checkpoints, "{}");
    }

    /**
     * Deserializes stored step-level checkpoints JSON.
     *
     * @param json stored JSON object string
     * @return immutable checkpoint map
     */
    static Map<String, PlanStepCheckpoint> readCheckpoints(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            Map<String, PlanStepCheckpoint> parsed = MAPPER.readValue(json, CHECKPOINTS_TYPE);
            return parsed == null ? Collections.emptyMap() : Collections.unmodifiableMap(parsed);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize orchestration step checkpoints", ex);
        }
    }

    private OrchestrationPlan mapPlan(ResultSet rs, int rowNum) throws SQLException {
        String stateRaw = rs.getString("workflow_state");
        return OrchestrationPlan.restore(OrchestrationPlan.PlanState.builder()
                .id(rs.getString("id"))
                .parentRunId(rs.getString("parent_run_id"))
                .ownerUserId(rs.getString("owner_user_id"))
                .title(rs.getString("title"))
                .requirementText(rs.getString("requirement_text"))
                .workspaceRoot(rs.getString("workspace_root"))
                .targetServices(readList(rs.getString("target_services_json"), STRINGS_TYPE))
                .executionEngine(ExecutionEngineMode.valueOf(rs.getString("execution_engine")))
                .workflowState(stateRaw == null ? null : WorkflowState.valueOf(stateRaw))
                .hitlPolicy(HitlPolicy.valueOf(rs.getString("hitl_policy")))
                .designRequired(rs.getInt("design_required") == 1)
                .laneId(rs.getString("lane_id"))
                .clientRequestId(rs.getString("client_request_id"))
                .retryCounts(readRetryCounters(rs.getString("retry_counts_json")))
                .artifacts(readList(rs.getString("artifacts_json"), ARTIFACTS_TYPE))
                .clarificationJson(rs.getString("clarification_json"))
                .conflictWarnings(readList(rs.getString("conflict_warnings_json"), STRINGS_TYPE))
                .lastErrorCode(rs.getString("last_error_code"))
                .lastErrorSummary(rs.getString("last_error_summary"))
                .lastEventSeq(rs.getLong("last_event_seq"))
                .revision(rs.getInt("revision"))
                .summary(rs.getString("summary"))
                .approvalMode(PlanExecutionMode.valueOf(rs.getString("approval_mode")))
                .approvalStatus(PlanApprovalStatus.valueOf(rs.getString("approval_status")))
                .approvalComment(rs.getString("approval_comment"))
                .steps(readSteps(rs.getString("steps_json")))
                .stepCheckpoints(readCheckpoints(rs.getString("step_checkpoints_json")))
                .version(rs.getLong("version"))
                .createdAt(Instant.ofEpochMilli(rs.getLong("created_at")))
                .updatedAt(Instant.ofEpochMilli(rs.getLong("updated_at")))
                .decidedAt(instant(rs, "decided_at"))
                .build());
    }

    private static WorkflowRetryCounters readRetryCounters(String json) {
        if (json == null || json.isBlank() || "{}".equals(json.trim())) {
            return WorkflowRetryCounters.empty();
        }
        try {
            WorkflowRetryCounters parsed = MAPPER.readValue(json, WorkflowRetryCounters.class);
            return parsed == null ? WorkflowRetryCounters.empty() : parsed;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize workflow retry counters", ex);
        }
    }

    private static <T> List<T> readList(String json, TypeReference<List<T>> type) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<T> parsed = MAPPER.readValue(json, type);
            return parsed == null ? List.of() : Collections.unmodifiableList(parsed);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize orchestration plan JSON list", ex);
        }
    }

    private static String writeJson(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize orchestration plan field", ex);
        }
    }

    private static String enumName(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : Instant.ofEpochMilli(value);
    }

    private static Long millis(Instant value) {
        return value == null ? null : value.toEpochMilli();
    }
}
