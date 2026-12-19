package com.example.agentweb.app.orchestration;

import com.example.agentweb.domain.orchestration.DelegationWorktree;
import lombok.Builder;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared immutable view models, commands, and MCP tool result wrappers used
 * between orchestration application services and interface controllers.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public final class OrchestrationViewModels {

    private OrchestrationViewModels() {
    }

    /**
     * Public delegation view matching {@code contract-list-run-delegations}.
     *
     * @param delegationId      delegation ID
     * @param agentId           role agent ID
     * @param mentionName       frozen mention name
     * @param displayName       frozen display name
     * @param revision          frozen role revision
     * @param sequenceNo        sequence number inside parent run
     * @param resumedFromId     source delegation ID if resumed
     * @param workspaceMode     {@code READ_ONLY} or {@code ISOLATED_WRITE}
     * @param status            current lifecycle status
     * @param output            accumulated output text
     * @param worktree          isolated worktree metadata, may be {@code null}
     * @param integrationStatus integration status
     * @param cleanupStatus     cleanup status
     * @param failureCode       structured failure code
     * @param publicError       safe public error message
     * @param createdAt         creation time
     * @param startedAt         start time
     * @param finishedAt        terminal time
     * @since 2026-12-19
     */
    @Builder
    public record DelegationView(
            String delegationId,
            String agentId,
            String mentionName,
            String displayName,
            int revision,
            int sequenceNo,
            String resumedFromId,
            String workspaceMode,
            String status,
            String output,
            DelegationWorktree worktree,
            String integrationStatus,
            String cleanupStatus,
            String failureCode,
            String publicError,
            Instant createdAt,
            Instant startedAt,
            Instant finishedAt) {
    }

    /**
     * Dynamic delegations grouped by parent {@code ChatRun} for session history restore.
     *
     * @param runId              parent ChatRun ID
     * @param userMessageId      associated user message ID
     * @param assistantMessageId associated persisted assistant message ID, may be {@code null}
     * @param delegations        ordered delegations belonging to the run
     * @since 2026-12-19
     */
    public record SessionRunDelegationsView(
            String runId,
            long userMessageId,
            Long assistantMessageId,
            List<DelegationView> delegations) {

        /** Defensively copies {@code delegations} to an unmodifiable list. */
        public SessionRunDelegationsView {
            delegations = delegations == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(delegations));
        }
    }

    /**
     * Summary of a role agent authorized for dynamic orchestration dispatch.
     *
     * @param agentId         role agent ID
     * @param mentionName     mention name
     * @param displayName     display name
     * @param description     role description
     * @param workspaceAccess configured workspace access level
     * @param revision        latest published revision
     * @since 2026-12-19
     */
    public record RoleAgentSummaryView(
            String agentId,
            String mentionName,
            String displayName,
            String description,
            String workspaceAccess,
            int revision) {
    }

    /**
     * Result payload matching {@code contract-manual-delegation-worktree-action}.
     *
     * @param delegationId      delegation ID
     * @param integrationStatus resulting integration status
     * @param cleanupStatus     resulting cleanup status
     * @param conflictFiles     conflicting file paths, if any
     * @param message           safe operation summary
     * @since 2026-12-19
     */
    public record DelegationWorktreeActionView(
            String delegationId,
            String integrationStatus,
            String cleanupStatus,
            List<String> conflictFiles,
            String message) {

        /** Defensively copies {@code conflictFiles}. */
        public DelegationWorktreeActionView {
            conflictFiles = conflictFiles == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(conflictFiles));
            message = message == null ? "" : message;
        }
    }

    /**
     * Command carrying {@code spawn_role_agent} arguments.
     *
     * @param mentionName          target role mention name
     * @param taskPrompt           custom task prompt
     * @param targetRepos          optional target relative repo paths
     * @param includeDirtyBaseline opt-in flag for anonymous tracked dirty baseline
     * @param resumeDelegationId   optional source delegation ID for follow-up turn
     * @param clientRequestId      optional idempotency key within parent run
     * @since 2026-12-19
     */
    @Builder
    public record SpawnDelegationCommand(
            String mentionName,
            String taskPrompt,
            List<String> targetRepos,
            boolean includeDirtyBaseline,
            String resumeDelegationId,
            String clientRequestId) {
    }

    /**
     * Structured outcome returned from an MCP tool handler.
     *
     * @param error   {@code true} when mapped to MCP {@code isError = true}
     * @param payload JSON-serializable response map
     * @since 2026-12-19
     */
    public record McpToolResult(boolean error, Map<String, Object> payload) {

        /**
         * Creates a successful MCP tool result.
         *
         * @param payload response map
         * @return non-error result
         */
        public static McpToolResult ok(Map<String, Object> payload) {
            return new McpToolResult(false,
                    Collections.unmodifiableMap(new LinkedHashMap<>(payload)));
        }

        /**
         * Creates a structured error MCP tool result.
         *
         * @param code    machine-readable error code
         * @param message human-readable error message
         * @return error result
         */
        public static McpToolResult error(String code, String message) {
            return error(code, message, Collections.emptyMap());
        }

        /**
         * Creates a structured error MCP tool result with extra diagnostic fields.
         *
         * @param code    machine-readable error code
         * @param message human-readable error message
         * @param extra   additional fields to include in payload
         * @return error result
         */
        public static McpToolResult error(String code, String message, Map<String, Object> extra) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("errorCode", code);
            body.put("message", message == null ? "" : message);
            if (extra != null) {
                body.putAll(extra);
            }
            return new McpToolResult(true, Collections.unmodifiableMap(body));
        }
    }
}
