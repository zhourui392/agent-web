package com.example.agentweb.infra.orchestration;

import com.example.agentweb.domain.orchestration.OrchestrationPlanEventRepository;
import com.example.agentweb.domain.orchestration.WorkflowPlanEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * SQLite JDBC repository for append-only {@link WorkflowPlanEvent} streams.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Repository
public class SqliteOrchestrationPlanEventRepository implements OrchestrationPlanEventRepository {

    private static final int DEFAULT_LIMIT = 100;
    private static final int MAX_LIMIT = 500;
    private final Object appendLock = new Object();
    private final JdbcTemplate jdbc;

    /**
     * Constructs the SQLite orchestration plan event repository.
     *
     * @param jdbc Spring JDBC template bound to SQLite
     */
    public SqliteOrchestrationPlanEventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public WorkflowPlanEvent append(String planId, String eventType, String payloadJson, Instant createdAt) {
        Instant ts = Objects.requireNonNull(createdAt, "createdAt");
        String normalizedPayload = payloadJson == null ? "{}" : payloadJson;
        synchronized (appendLock) {
            long nextSeq = findLatestSeq(planId) + 1L;
            jdbc.update("INSERT INTO orchestration_plan_event (plan_id, seq, event_type, payload_json, created_at) "
                            + "VALUES (?,?,?,?,?)",
                    planId, nextSeq, eventType, normalizedPayload, ts.toEpochMilli());
            jdbc.update("UPDATE agent_orchestration_plan SET last_event_seq=? WHERE id=? AND last_event_seq < ?",
                    nextSeq, planId, nextSeq);
            return new WorkflowPlanEvent(planId, nextSeq, eventType, normalizedPayload, ts);
        }
    }

    @Override
    public List<WorkflowPlanEvent> findAfterSeq(String planId, long afterSeq, int limit) {
        int safeLimit = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        return jdbc.query(
                "SELECT plan_id, seq, event_type, payload_json, created_at "
                        + "FROM orchestration_plan_event "
                        + "WHERE plan_id=? AND seq>? ORDER BY seq ASC LIMIT ?",
                this::mapEvent, planId, Math.max(0L, afterSeq), safeLimit);
    }

    @Override
    public long findLatestSeq(String planId) {
        Long max = jdbc.queryForObject(
                "SELECT COALESCE(MAX(seq), 0) FROM orchestration_plan_event WHERE plan_id=?",
                Long.class, planId);
        return max == null ? 0L : max;
    }

    private WorkflowPlanEvent mapEvent(ResultSet rs, int rowNum) throws SQLException {
        return new WorkflowPlanEvent(
                rs.getString("plan_id"),
                rs.getLong("seq"),
                rs.getString("event_type"),
                rs.getString("payload_json"),
                Instant.ofEpochMilli(rs.getLong("created_at")));
    }
}
