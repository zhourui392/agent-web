package com.example.agentweb.domain.orchestration;

import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * Aggregate root representing a single dynamic role agent delegation issued by a
 * master agent within a parent {@code ChatRun}.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Getter
public final class AgentDelegation {

    /** Maximum persisted output characters per delegation. */
    public static final int MAX_OUTPUT_CHARS = 262_144;
    /** Failure code applied when service restart interrupts an active delegation. */
    public static final String FAILURE_RESTART_INTERRUPTED = "SERVICE_RESTART_INTERRUPTED";

    private final String id;
    private final String parentRunId;
    private final String agentId;
    private final int revision;
    private final int sequenceNo;
    private final String clientRequestId;
    private final String resumedFromId;
    private final String taskPrompt;
    private final DelegationWorkspaceMode workspaceMode;
    private final String snapshotJson;
    private final Instant createdAt;

    private DelegationStatus status;
    private String runtimeHandleJson;
    private String resumeId;
    private String outputText;
    private String worktreeJson;
    private DelegationIntegrationStatus integrationStatus;
    private DelegationCleanupStatus cleanupStatus;
    private String failureCode;
    private String publicError;
    private long version;
    private long loadedVersion;
    private Instant startedAt;
    private Instant finishedAt;

    private AgentDelegation(DelegationState state, boolean restoring) {
        this.id = requireText(state.id(), "id");
        this.parentRunId = requireText(state.parentRunId(), "parentRunId");
        this.agentId = requireText(state.agentId(), "agentId");
        if (state.revision() < 1) {
            throw new IllegalArgumentException("revision must be >= 1");
        }
        if (state.sequenceNo() < 1) {
            throw new IllegalArgumentException("sequenceNo must be >= 1");
        }
        this.revision = state.revision();
        this.sequenceNo = state.sequenceNo();
        this.clientRequestId = normalizeOptional(state.clientRequestId());
        this.resumedFromId = normalizeOptional(state.resumedFromId());
        this.taskPrompt = requireText(state.taskPrompt(), "taskPrompt");
        this.workspaceMode = Objects.requireNonNull(state.workspaceMode(), "workspaceMode");
        this.snapshotJson = requireText(state.snapshotJson(), "snapshotJson");
        this.createdAt = Objects.requireNonNull(state.createdAt(), "createdAt");
        if (restoring) {
            applyRestoredState(state);
        } else {
            this.status = DelegationStatus.PENDING;
            this.outputText = "";
            this.integrationStatus = DelegationIntegrationStatus.NONE;
            this.cleanupStatus = DelegationCleanupStatus.NONE;
            this.version = 0L;
            this.loadedVersion = 0L;
        }
    }

    private void applyRestoredState(DelegationState state) {
        this.status = Objects.requireNonNull(state.status(), "status");
        this.runtimeHandleJson = state.runtimeHandleJson();
        this.resumeId = normalizeOptional(state.resumeId());
        this.outputText = state.outputText() == null ? "" : state.outputText();
        this.worktreeJson = state.worktreeJson();
        this.integrationStatus = state.integrationStatus() == null
                ? DelegationIntegrationStatus.NONE
                : state.integrationStatus();
        this.cleanupStatus = state.cleanupStatus() == null
                ? DelegationCleanupStatus.NONE
                : state.cleanupStatus();
        this.failureCode = state.failureCode();
        this.publicError = state.publicError();
        this.version = Math.max(0L, state.version());
        this.loadedVersion = this.version;
        this.startedAt = state.startedAt();
        this.finishedAt = state.finishedAt();
    }

    /**
     * Synchronizes {@code loadedVersion} after a successful repository update so
     * subsequent updates match the stored optimistic lock version.
     */
    public void markPersisted() {
        this.loadedVersion = this.version;
    }

    /**
     * Creates a new delegation in {@link DelegationStatus#PENDING} state.
     *
     * @param state initial delegation attributes
     * @return new aggregate
     */
    public static AgentDelegation create(DelegationState state) {
        return new AgentDelegation(Objects.requireNonNull(state, "state"), false);
    }

    /**
     * Restores a persisted delegation without changing its optimistic lock version.
     *
     * @param state persisted delegation state
     * @return restored aggregate
     */
    public static AgentDelegation restore(DelegationState state) {
        return new AgentDelegation(Objects.requireNonNull(state, "state"), true);
    }

    /**
     * Binds an allocated or reused worktree JSON snapshot.
     *
     * @param json serialized worktree metadata
     * @return {@code true} if updated
     */
    public boolean bindWorktree(String json) {
        if (isBlank(json) || status.isTerminal()) {
            return false;
        }
        this.worktreeJson = json;
        this.integrationStatus = DelegationIntegrationStatus.UNMERGED;
        this.cleanupStatus = DelegationCleanupStatus.ACTIVE;
        this.version++;
        return true;
    }

    /**
     * Transitions from {@code PENDING} to {@code RUNNING}.
     *
     * @param handleJson serialized runtime handle
     * @param now        start timestamp
     * @return {@code true} if transitioned
     */
    public boolean markRunning(String handleJson, Instant now) {
        if (status != DelegationStatus.PENDING) {
            return false;
        }
        this.status = DelegationStatus.RUNNING;
        this.runtimeHandleJson = handleJson;
        this.startedAt = Objects.requireNonNull(now, "now");
        this.version++;
        return true;
    }

    /**
     * Records the CLI resume/session identifier if non-blank and changed.
     *
     * @param newResumeId resume identifier
     * @return {@code true} if changed
     */
    public boolean recordResumeId(String newResumeId) {
        String normalized = normalizeOptional(newResumeId);
        if (normalized == null || normalized.equals(this.resumeId)) {
            return false;
        }
        this.resumeId = normalized;
        this.version++;
        return true;
    }

    /**
     * Appends output text up to {@link #MAX_OUTPUT_CHARS} while non-terminal.
     *
     * @param delta text chunk to append
     * @return {@code true} if any characters were appended
     */
    public boolean appendOutput(String delta) {
        if (delta == null || delta.isEmpty() || status.isTerminal()) {
            return false;
        }
        int remaining = MAX_OUTPUT_CHARS - outputText.length();
        if (remaining <= 0) {
            return false;
        }
        this.outputText = delta.length() <= remaining
                ? outputText + delta
                : outputText + delta.substring(0, remaining);
        this.version++;
        return true;
    }

    /**
     * Transitions from {@code RUNNING} to {@code SNAPSHOTTING}.
     *
     * @return {@code true} if transitioned
     */
    public boolean beginSnapshotting() {
        if (status != DelegationStatus.RUNNING) {
            return false;
        }
        this.status = DelegationStatus.SNAPSHOTTING;
        this.version++;
        return true;
    }

    /**
     * Transitions from {@code RUNNING} or {@code SNAPSHOTTING} to {@code SUCCEEDED}.
     *
     * @param updatedWorktreeJson optional updated worktree JSON
     * @param now                 completion timestamp
     * @return {@code true} if transitioned
     */
    public boolean succeed(String updatedWorktreeJson, Instant now) {
        if (status != DelegationStatus.RUNNING && status != DelegationStatus.SNAPSHOTTING) {
            return false;
        }
        if (!isBlank(updatedWorktreeJson)) {
            this.worktreeJson = updatedWorktreeJson;
        }
        this.status = DelegationStatus.SUCCEEDED;
        this.failureCode = null;
        this.publicError = null;
        this.finishedAt = Objects.requireNonNull(now, "now");
        this.version++;
        return true;
    }

    /**
     * Transitions any active delegation to {@code FAILED}.
     *
     * @param code  structured failure code
     * @param error safe public error message
     * @param now   terminal timestamp
     * @return {@code true} if transitioned
     */
    public boolean fail(String code, String error, Instant now) {
        if (status.isTerminal()) {
            return false;
        }
        this.status = DelegationStatus.FAILED;
        this.failureCode = normalizeOptional(code);
        this.publicError = normalizeOptional(error);
        this.finishedAt = Objects.requireNonNull(now, "now");
        this.version++;
        return true;
    }

    /**
     * Requests cancellation, completing immediately if still {@code PENDING}.
     *
     * @param now timestamp
     * @return {@code true} if state changed
     */
    public boolean requestCancellation(Instant now) {
        if (status.isTerminal() || status == DelegationStatus.CANCEL_REQUESTED) {
            return false;
        }
        Instant ts = Objects.requireNonNull(now, "now");
        if (status == DelegationStatus.PENDING) {
            this.status = DelegationStatus.CANCELLED;
            this.finishedAt = ts;
        } else {
            this.status = DelegationStatus.CANCEL_REQUESTED;
        }
        this.version++;
        return true;
    }

    /**
     * Marks any active delegation as {@code CANCELLED}.
     *
     * @param now terminal timestamp
     * @return {@code true} if transitioned
     */
    public boolean markCancelled(Instant now) {
        if (status.isTerminal()) {
            return false;
        }
        this.status = DelegationStatus.CANCELLED;
        this.finishedAt = Objects.requireNonNull(now, "now");
        this.version++;
        return true;
    }

    /**
     * Interrupts any active delegation on restart while preserving worktree metadata.
     *
     * @param error safe interruption message
     * @param now   terminal timestamp
     * @return {@code true} if transitioned
     */
    public boolean interrupt(String error, Instant now) {
        if (status.isTerminal()) {
            return false;
        }
        this.status = DelegationStatus.INTERRUPTED;
        this.failureCode = FAILURE_RESTART_INTERRUPTED;
        this.publicError = isBlank(error) ? "服务重启后任务已中断" : error.trim();
        this.finishedAt = Objects.requireNonNull(now, "now");
        this.version++;
        return true;
    }

    /**
     * Updates integration status and optional serialized worktree state.
     *
     * @param newStatus           new integration status
     * @param updatedWorktreeJson optional updated worktree JSON
     * @return {@code true} if updated
     */
    public boolean recordIntegration(DelegationIntegrationStatus newStatus, String updatedWorktreeJson) {
        Objects.requireNonNull(newStatus, "newStatus");
        this.integrationStatus = newStatus;
        if (!isBlank(updatedWorktreeJson)) {
            this.worktreeJson = updatedWorktreeJson;
        }
        this.version++;
        return true;
    }

    /**
     * Updates cleanup status and transitions unmerged or conflicted worktrees to
     * {@link DelegationIntegrationStatus#DISCARDED} when cleaned.
     *
     * @param newCleanupStatus    new cleanup status
     * @param updatedWorktreeJson optional updated worktree JSON
     * @return {@code true} if updated
     */
    public boolean recordCleanup(DelegationCleanupStatus newCleanupStatus, String updatedWorktreeJson) {
        Objects.requireNonNull(newCleanupStatus, "newCleanupStatus");
        this.cleanupStatus = newCleanupStatus;
        if (!isBlank(updatedWorktreeJson)) {
            this.worktreeJson = updatedWorktreeJson;
        }
        if (newCleanupStatus == DelegationCleanupStatus.CLEANED
                && (integrationStatus == DelegationIntegrationStatus.UNMERGED
                || integrationStatus == DelegationIntegrationStatus.CONFLICT)) {
            this.integrationStatus = DelegationIntegrationStatus.DISCARDED;
        }
        this.version++;
        return true;
    }

    /**
     * Validates that this delegation can be resumed for a follow-up turn.
     *
     * @throws IllegalStateException if not terminal, missing {@code resumeId}, or write worktree is inactive
     */
    public void requireResumable() {
        if (!status.isTerminal()) {
            throw new IllegalStateException("Delegation must be terminal before resuming: " + id);
        }
        if (isBlank(resumeId)) {
            throw new IllegalStateException("Delegation has no resumeId to continue: " + id);
        }
        if (workspaceMode == DelegationWorkspaceMode.ISOLATED_WRITE
                && (cleanupStatus != DelegationCleanupStatus.ACTIVE || isBlank(worktreeJson))) {
            throw new IllegalStateException("Isolated worktree is no longer active for resume: " + id);
        }
    }

    private static String requireText(String value, String field) {
        if (isBlank(value)) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    private static String normalizeOptional(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * Snapshot parameter record for creating or restoring an {@link AgentDelegation}.
     *
     * @param id                delegation UUID
     * @param parentRunId       parent ChatRun ID
     * @param agentId           target sub-agent ID
     * @param revision          frozen role revision
     * @param sequenceNo        monotonic sequence number inside parent run
     * @param clientRequestId   optional idempotency key
     * @param resumedFromId     optional source delegation ID
     * @param taskPrompt        custom task prompt
     * @param workspaceMode     execution workspace mode
     * @param status            current status (ignored by {@link #create})
     * @param snapshotJson      frozen role configuration snapshot JSON
     * @param runtimeHandleJson serialized runtime handle JSON
     * @param resumeId          CLI resume/session ID
     * @param outputText        accumulated output text
     * @param worktreeJson      serialized isolated worktree metadata
     * @param integrationStatus integration status
     * @param cleanupStatus     cleanup status
     * @param failureCode       structured failure code
     * @param publicError       public error summary
     * @param version           optimistic lock version
     * @param createdAt         creation timestamp
     * @param startedAt         start timestamp
     * @param finishedAt        terminal timestamp
     * @since 2026-12-19
     */
    @Builder(builderClassName = "Builder")
    public record DelegationState(
            String id,
            String parentRunId,
            String agentId,
            int revision,
            int sequenceNo,
            String clientRequestId,
            String resumedFromId,
            String taskPrompt,
            DelegationWorkspaceMode workspaceMode,
            DelegationStatus status,
            String snapshotJson,
            String runtimeHandleJson,
            String resumeId,
            String outputText,
            String worktreeJson,
            DelegationIntegrationStatus integrationStatus,
            DelegationCleanupStatus cleanupStatus,
            String failureCode,
            String publicError,
            long version,
            Instant createdAt,
            Instant startedAt,
            Instant finishedAt) {
    }
}
