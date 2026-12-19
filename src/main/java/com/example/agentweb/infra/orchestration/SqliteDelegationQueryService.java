package com.example.agentweb.infra.orchestration;

import com.example.agentweb.app.orchestration.DelegationQueryService;
import com.example.agentweb.app.orchestration.DelegationWorktreeJsonCodec;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.DelegationView;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.SessionRunDelegationsView;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.chat.ChatSession;
import com.example.agentweb.domain.chat.SessionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SQLite CQRS read implementation of {@link DelegationQueryService} supporting
 * session refresh and history restore of dynamic delegation cards.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
public class SqliteDelegationQueryService implements DelegationQueryService {

    private static final String QUERY_BY_SESSION =
            "SELECT cr.id AS run_id, cr.user_message_id, cr.assistant_message_id, "
                    + "d.id AS delegation_id, d.agent_id, d.revision, d.sequence_no, "
                    + "d.resumed_from_id, d.workspace_mode, d.status, d.snapshot_json, "
                    + "d.output_text, d.worktree_json, d.integration_status, d.cleanup_status, "
                    + "d.failure_code, d.public_error, d.created_at, d.started_at, d.finished_at "
                    + "FROM agent_delegation d "
                    + "JOIN chat_run cr ON cr.id = d.parent_run_id "
                    + "WHERE cr.session_id = ? "
                    + "ORDER BY cr.created_at ASC, d.sequence_no ASC";

    private final JdbcTemplate jdbc;
    private final SessionRepository sessionRepository;
    private final CurrentUserProvider currentUserProvider;
    private final SubAgentSnapshotCodec snapshotCodec;
    private final DelegationWorktreeJsonCodec worktreeCodec;

    /**
     * Constructs the SQLite delegation query service.
     *
     * @param jdbc                Spring JDBC template bound to SQLite
     * @param sessionRepository   session repository for ownership verification
     * @param currentUserProvider authenticated user provider
     * @param snapshotCodec       role snapshot JSON codec
     * @param worktreeCodec       worktree metadata JSON codec
     */
    public SqliteDelegationQueryService(JdbcTemplate jdbc,
                                        SessionRepository sessionRepository,
                                        CurrentUserProvider currentUserProvider,
                                        SubAgentSnapshotCodec snapshotCodec,
                                        DelegationWorktreeJsonCodec worktreeCodec) {
        this.jdbc = jdbc;
        this.sessionRepository = sessionRepository;
        this.currentUserProvider = currentUserProvider;
        this.snapshotCodec = snapshotCodec;
        this.worktreeCodec = worktreeCodec;
    }

    @Override
    public List<SessionRunDelegationsView> listBySession(String sessionId) {
        requireAuthorizedSession(sessionId);
        Map<String, RunGroupAccumulator> grouped = new LinkedHashMap<>();
        jdbc.query(QUERY_BY_SESSION, rs -> {
            String runId = rs.getString("run_id");
            long userMsgId = rs.getLong("user_message_id");
            Long assistantMsgId = nullableLong(rs, "assistant_message_id");
            RunGroupAccumulator group = grouped.computeIfAbsent(
                    runId, key -> new RunGroupAccumulator(key, userMsgId, assistantMsgId));
            group.delegations.add(mapDelegationView(rs));
        }, sessionId);
        List<SessionRunDelegationsView> result = new ArrayList<>(grouped.size());
        for (RunGroupAccumulator group : grouped.values()) {
            result.add(group.toView());
        }
        return result;
    }

    private void requireAuthorizedSession(String sessionId) {
        ChatSession session = sessionRepository.findById(sessionId);
        String currentUserId = currentUserProvider.currentUserId();
        if (session == null || session.getUserId() == null || currentUserId == null
                || !session.getUserId().equals(currentUserId)) {
            throw new IllegalArgumentException("Chat session is unavailable");
        }
    }

    private DelegationView mapDelegationView(ResultSet rs) throws SQLException {
        SubAgentSnapshotCodec.ExecutionSnapshot snapshot =
                snapshotCodec.readSnapshot(rs.getString("snapshot_json"));
        return DelegationView.builder()
                .delegationId(rs.getString("delegation_id"))
                .agentId(rs.getString("agent_id"))
                .mentionName(snapshot.mentionName())
                .displayName(snapshot.displayName())
                .revision(rs.getInt("revision"))
                .sequenceNo(rs.getInt("sequence_no"))
                .resumedFromId(rs.getString("resumed_from_id"))
                .workspaceMode(rs.getString("workspace_mode"))
                .status(rs.getString("status"))
                .output(rs.getString("output_text"))
                .worktree(worktreeCodec.readWorktree(rs.getString("worktree_json")))
                .integrationStatus(rs.getString("integration_status"))
                .cleanupStatus(rs.getString("cleanup_status"))
                .failureCode(rs.getString("failure_code"))
                .publicError(rs.getString("public_error"))
                .createdAt(instant(rs, "created_at"))
                .startedAt(instant(rs, "started_at"))
                .finishedAt(instant(rs, "finished_at"))
                .build();
    }

    private Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : Instant.ofEpochMilli(value);
    }

    /**
     * Mutable row accumulator grouping delegations by parent {@code ChatRun}.
     *
     * @since 2026-12-19
     */
    private static final class RunGroupAccumulator {

        private final String runId;
        private final long userMessageId;
        private final Long assistantMessageId;
        private final List<DelegationView> delegations = new ArrayList<>();

        private RunGroupAccumulator(String runId, long userMessageId, Long assistantMessageId) {
            this.runId = runId;
            this.userMessageId = userMessageId;
            this.assistantMessageId = assistantMessageId;
        }

        private SessionRunDelegationsView toView() {
            return new SessionRunDelegationsView(runId, userMessageId, assistantMessageId, delegations);
        }
    }
}
