package com.example.agentweb.infra.chatrun;

import com.example.agentweb.app.chatrun.ActiveChatRunView;
import com.example.agentweb.app.chatrun.ChatRunExecutionContext;
import com.example.agentweb.app.chatrun.ChatRunHistoryMessageView;
import com.example.agentweb.app.chatrun.ChatRunQueryService;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.chatrun.ChatRunStatus;
import com.example.agentweb.domain.shared.AgentType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * SQLite CQRS projections for run restoration and background execution inputs.
 *
 * @author zhourui(V33215020)
 * @since 2026-07-22
 */
@Component
public class SqliteChatRunQueryService implements ChatRunQueryService {

    private static final String ACTIVE_CHAT_RUNS =
            "FROM chat_run r JOIN chat_session s ON s.id=r.session_id "
                    + "WHERE r.status IN ('PENDING','RUNNING','CANCEL_REQUESTED') "
                    + "AND r.run_origin='CHAT' AND s.session_kind='CHAT'";

    private final JdbcTemplate jdbc;
    private final CurrentUserProvider currentUserProvider;
    private final SqliteTransientLockRetry lockRetry;

    public SqliteChatRunQueryService(JdbcTemplate jdbc, CurrentUserProvider currentUserProvider) {
        this.jdbc = jdbc;
        this.currentUserProvider = currentUserProvider;
        this.lockRetry = new SqliteTransientLockRetry();
    }

    @Override
    public List<ActiveChatRunView> findActiveForCurrentUser() {
        boolean filter = currentUserProvider.shouldFilter();
        String sql = "SELECT r.id, r.session_id, r.status, r.last_event_seq, r.started_at, r.created_at, "
                + "s.agent_type, s.working_dir FROM chat_run r JOIN chat_session s ON s.id=r.session_id "
                + "WHERE r.status IN ('PENDING','RUNNING','CANCEL_REQUESTED')"
                + " AND r.run_origin='CHAT' AND s.session_kind='CHAT'"
                + (filter ? " AND (s.user_id IS NULL OR s.user_id=?)" : "")
                + " ORDER BY r.created_at DESC";
        if (filter) {
            return jdbc.query(sql, this::mapActive, currentUserProvider.currentUserId());
        }
        return jdbc.query(sql, this::mapActive);
    }

    @Override
    public long countActiveRuns() {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) " + ACTIVE_CHAT_RUNS, Long.class);
        return count == null ? 0L : count.longValue();
    }

    @Override
    public List<String> findActiveRunIds() {
        return lockRetry.execute(() -> jdbc.queryForList(
                "SELECT r.id " + ACTIVE_CHAT_RUNS + " ORDER BY r.created_at ASC, r.id ASC",
                String.class));
    }

    @Override
    public Optional<ChatRunExecutionContext> findExecutionContext(String runId) {
        boolean filter = currentUserProvider.shouldFilter();
        String sql = "SELECT r.id AS run_id, r.session_id, r.user_message_id, r.recall_enabled, "
                + "s.agent_type, s.working_dir, s.resume_id, s.env, s.user_id, m.content AS message, "
                + "s.mode_snapshot, h.file_path AS handoff_file_path "
                + "FROM chat_run r JOIN chat_session s ON s.id=r.session_id "
                + "JOIN chat_message m ON m.id=r.user_message_id AND m.session_id=r.session_id "
                + "LEFT JOIN handoff_document h ON h.id=s.handoff_document_id "
                + "WHERE r.id=? AND r.run_origin='CHAT' AND s.session_kind='CHAT'"
                + (filter ? " AND (s.user_id IS NULL OR s.user_id=?)" : "");
        List<ChatRunExecutionContext> found = filter
                ? jdbc.query(sql, this::mapExecutionContext, runId, currentUserProvider.currentUserId())
                : jdbc.query(sql, this::mapExecutionContext, runId);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    private ActiveChatRunView mapActive(ResultSet rs, int rowNum) throws SQLException {
        long startedAt = rs.getLong("started_at");
        Long nullableStartedAt = rs.wasNull() ? null : Long.valueOf(startedAt);
        return new ActiveChatRunView(rs.getString("id"), rs.getString("session_id"),
                ChatRunStatus.valueOf(rs.getString("status")), rs.getString("agent_type"),
                rs.getString("working_dir"), rs.getLong("last_event_seq"), nullableStartedAt,
                rs.getLong("created_at"));
    }

    private ChatRunExecutionContext mapExecutionContext(ResultSet rs, int rowNum) throws SQLException {
        String sessionId = rs.getString("session_id");
        long messageId = rs.getLong("user_message_id");
        return new ChatRunExecutionContext(rs.getString("run_id"), sessionId, messageId,
                AgentType.valueOf(rs.getString("agent_type")), rs.getString("working_dir"),
                rs.getString("resume_id"), rs.getString("env"), rs.getString("user_id"),
                rs.getString("message"), rs.getInt("recall_enabled") != 0,
                loadHistory(sessionId, messageId),
                readModeSnapshot(rs.getString("mode_snapshot")),
                rs.getString("handoff_file_path"));
    }

    /** mode_snapshot JSON → ModeSnapshot；空或损坏按无模式处理（老数据兼容）。 */
    private static com.example.agentweb.domain.mode.ModeSnapshot readModeSnapshot(String json) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(json, com.example.agentweb.domain.mode.ModeSnapshot.class);
        } catch (java.io.IOException ex) {
            return null;
        }
    }

    private List<ChatRunHistoryMessageView> loadHistory(String sessionId, long beforeMessageId) {
        return jdbc.query("SELECT role, content FROM chat_message WHERE session_id=? AND id<? ORDER BY id ASC",
                (rs, rowNum) -> new ChatRunHistoryMessageView(
                        rs.getString("role"), rs.getString("content")),
                sessionId, beforeMessageId);
    }
}
