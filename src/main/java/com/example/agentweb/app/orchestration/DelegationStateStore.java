package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.chatrun.ChatRunLifecycleService;
import com.example.agentweb.app.orchestration.port.IntegrationOutcome;
import com.example.agentweb.app.orchestration.port.RepoIntegrationResult;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.AgentDelegationRepository;
import com.example.agentweb.domain.orchestration.DelegationCleanupStatus;
import com.example.agentweb.domain.orchestration.DelegationIntegrationStatus;
import com.example.agentweb.domain.orchestration.DelegationMergeLogEntry;
import com.example.agentweb.domain.orchestration.DelegationWorktree;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

/**
 * Short transactional state persistence and SSE event publisher for dynamic
 * role delegations. Never executes Git commands or subprocess waits inside
 * transactions.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Service
public class DelegationStateStore {

    private static final Logger LOG = LoggerFactory.getLogger(DelegationStateStore.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_OPTIMISTIC_RETRIES = 3;

    private final AgentDelegationRepository delegationRepository;
    private final ChatRunLifecycleService lifecycleService;
    private final SubAgentSnapshotCodec snapshotCodec;
    private final DelegationWorktreeJsonCodec worktreeCodec;
    private final Clock clock;
    private final ConcurrentMap<String, Object> runLocks = new ConcurrentHashMap<>();

    /**
     * Constructs the delegation state store.
     *
     * @param delegationRepository delegation repository
     * @param lifecycleService     parent ChatRun lifecycle event appender
     * @param snapshotCodec        role snapshot codec
     * @param worktreeCodec        worktree JSON codec
     * @param clock                wall clock
     */
    public DelegationStateStore(AgentDelegationRepository delegationRepository,
                                ChatRunLifecycleService lifecycleService,
                                SubAgentSnapshotCodec snapshotCodec,
                                DelegationWorktreeJsonCodec worktreeCodec,
                                Clock clock) {
        this.delegationRepository = delegationRepository;
        this.lifecycleService = lifecycleService;
        this.snapshotCodec = snapshotCodec;
        this.worktreeCodec = worktreeCodec;
        this.clock = clock;
    }

    /**
     * Reads a delegation by primary ID.
     *
     * @param delegationId delegation ID
     * @return matching delegation if present
     */
    public Optional<AgentDelegation> findById(String delegationId) {
        return delegationRepository.findById(delegationId);
    }

    /**
     * Lists all delegations belonging to a parent run ordered by sequence number.
     *
     * @param parentRunId parent ChatRun ID
     * @return delegations for the run
     */
    public java.util.List<AgentDelegation> findByParentRunId(String parentRunId) {
        return delegationRepository.findByParentRunId(parentRunId);
    }

    /**
     * Persists a newly created {@code PENDING} delegation and emits {@code delegation_created}.
     *
     * @param delegation new aggregate
     * @return persisted aggregate
     */
    @Transactional
    public AgentDelegation createPending(AgentDelegation delegation) {
        synchronized (lock(delegation.getParentRunId())) {
            delegationRepository.save(delegation);
            emitEvent(delegation, "delegation_created", basePayload(delegation));
            return delegation;
        }
    }

    /**
     * Binds worktree metadata and emits {@code delegation_status}.
     *
     * @param delegationId delegation ID
     * @param worktree     allocated or reused worktree
     * @return updated aggregate
     */
    @Transactional
    public AgentDelegation bindWorktree(String delegationId, DelegationWorktree worktree) {
        String json = worktreeCodec.writeWorktree(worktree);
        return mutateWithRetry(delegationId, del -> {
            if (!del.bindWorktree(json)) {
                return false;
            }
            emitEvent(del, "delegation_status", statusPayload(del));
            return true;
        });
    }

    /**
     * Marks a delegation as {@code RUNNING} and emits {@code delegation_status}.
     *
     * @param delegationId delegation ID
     * @param handleJson   serialized runtime handle
     * @return updated aggregate
     */
    @Transactional
    public AgentDelegation markRunning(String delegationId, String handleJson) {
        Instant now = clock.instant();
        return mutateWithRetry(delegationId, del -> {
            if (!del.markRunning(handleJson, now)) {
                return false;
            }
            emitEvent(del, "delegation_status", statusPayload(del));
            return true;
        });
    }

    /**
     * Records a CLI resume/session identifier captured from {@code provider_session}.
     *
     * @param delegationId delegation ID
     * @param resumeId     CLI session/thread identifier
     */
    @Transactional
    public void recordResumeId(String delegationId, String resumeId) {
        mutateWithRetry(delegationId, del -> del.recordResumeId(resumeId));
    }

    /**
     * Persists a batched output delta and emits {@code delegation_delta}.
     *
     * @param delegationId delegation ID
     * @param text         batched incremental output text
     */
    @Transactional
    public void flushOutputBatch(String delegationId, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        mutateWithRetry(delegationId, del -> {
            if (!del.appendOutput(text)) {
                return false;
            }
            Map<String, Object> payload = basePayload(del);
            payload.put("text", text);
            emitEvent(del, "delegation_delta", payload);
            return true;
        });
    }

    /**
     * Marks a running write delegation as {@code SNAPSHOTTING} and emits {@code delegation_status}.
     *
     * @param delegationId delegation ID
     * @return updated aggregate
     */
    @Transactional
    public AgentDelegation markSnapshotting(String delegationId) {
        return mutateWithRetry(delegationId, del -> {
            if (!del.beginSnapshotting()) {
                return false;
            }
            emitEvent(del, "delegation_status", statusPayload(del));
            return true;
        });
    }

    /**
     * Marks a delegation as {@code SUCCEEDED} and emits {@code delegation_result}.
     *
     * @param delegationId    delegation ID
     * @param updatedWorktree optional snapshotted worktree
     * @return updated aggregate
     */
    @Transactional
    public AgentDelegation completeSucceeded(String delegationId, DelegationWorktree updatedWorktree) {
        String json = updatedWorktree == null ? null : worktreeCodec.writeWorktree(updatedWorktree);
        Instant now = clock.instant();
        return mutateWithRetry(delegationId, del -> {
            if (!del.succeed(json, now)) {
                return false;
            }
            emitEvent(del, "delegation_result", resultPayload(del));
            return true;
        });
    }

    /**
     * Marks an active delegation as {@code FAILED} and emits {@code delegation_result}.
     *
     * @param delegationId delegation ID
     * @param code         structured failure code
     * @param publicError  safe public error summary
     * @return updated aggregate
     */
    @Transactional
    public AgentDelegation completeFailed(String delegationId, String code, String publicError) {
        Instant now = clock.instant();
        return mutateWithRetry(delegationId, del -> {
            if (!del.fail(code, publicError, now)) {
                return false;
            }
            emitEvent(del, "delegation_result", resultPayload(del));
            return true;
        });
    }

    /**
     * Requests cancellation on an active delegation and emits status or result event.
     *
     * @param delegationId delegation ID
     * @return updated aggregate
     */
    @Transactional
    public AgentDelegation requestStop(String delegationId) {
        Instant now = clock.instant();
        return mutateWithRetry(delegationId, del -> {
            if (!del.requestCancellation(now)) {
                return false;
            }
            String eventType = del.getStatus().isTerminal() ? "delegation_result" : "delegation_status";
            Map<String, Object> payload = del.getStatus().isTerminal() ? resultPayload(del) : statusPayload(del);
            emitEvent(del, eventType, payload);
            return true;
        });
    }

    /**
     * Marks an active delegation as {@code CANCELLED} and emits {@code delegation_result}.
     *
     * @param delegationId delegation ID
     * @return updated aggregate
     */
    @Transactional
    public AgentDelegation completeCancelled(String delegationId) {
        Instant now = clock.instant();
        return mutateWithRetry(delegationId, del -> {
            if (!del.markCancelled(now)) {
                return false;
            }
            emitEvent(del, "delegation_result", resultPayload(del));
            return true;
        });
    }

    /**
     * Records integration outcome, appends merge audit log rows, and emits {@code delegation_integrated}.
     *
     * @param delegationId delegation ID
     * @param outcome      integration outcome
     * @return updated aggregate
     */
    @Transactional
    public AgentDelegation recordIntegrationOutcome(String delegationId, IntegrationOutcome outcome) {
        Instant now = clock.instant();
        return mutateWithRetry(delegationId, del -> {
            DelegationWorktree existing = worktreeCodec.readWorktree(del.getWorktreeJson());
            String updatedJson = existing == null
                    ? null
                    : worktreeCodec.writeWorktree(existing.withIntegrationStatus(outcome.integrationStatus()));
            del.recordIntegration(outcome.integrationStatus(), updatedJson);
            for (RepoIntegrationResult repoResult : outcome.repoResults()) {
                delegationRepository.recordMergeLog(DelegationMergeLogEntry.builder()
                        .id(UUID.randomUUID().toString())
                        .delegationId(del.getId())
                        .repoRelPath(repoResult.getRepoRelPath())
                        .strategy(repoResult.getStrategy())
                        .beforeCommit(repoResult.getBeforeCommit())
                        .afterCommit(repoResult.getAfterCommit())
                        .outcome(repoResult.getOutcome())
                        .conflictFilesJson(worktreeCodec.writeStringList(repoResult.getConflictFiles()))
                        .createdAt(now)
                        .build());
            }
            Map<String, Object> payload = basePayload(del);
            payload.put("integrationStatus", outcome.integrationStatus().name());
            payload.put("conflictFiles", outcome.conflictFiles());
            payload.put("message", outcome.message());
            emitEvent(del, "delegation_integrated", payload);
            return true;
        });
    }

    /**
     * Records cleanup outcome and emits {@code delegation_integrated}.
     *
     * @param delegationId  delegation ID
     * @param cleanupStatus resulting cleanup status
     * @param message       safe summary message
     * @return updated aggregate
     */
    @Transactional
    public AgentDelegation recordCleanupOutcome(String delegationId,
                                                DelegationCleanupStatus cleanupStatus,
                                                String message) {
        return mutateWithRetry(delegationId, del -> {
            DelegationWorktree existing = worktreeCodec.readWorktree(del.getWorktreeJson());
            DelegationIntegrationStatus nextIntegration = nextIntegrationAfterCleanup(
                    del.getIntegrationStatus(), cleanupStatus);
            String updatedJson = existing == null
                    ? null
                    : worktreeCodec.writeWorktree(existing
                            .withCleanupStatus(cleanupStatus)
                            .withIntegrationStatus(nextIntegration));
            del.recordCleanup(cleanupStatus, updatedJson);
            Map<String, Object> payload = basePayload(del);
            payload.put("integrationStatus", del.getIntegrationStatus().name());
            payload.put("cleanupStatus", del.getCleanupStatus().name());
            payload.put("message", message == null ? "" : message);
            emitEvent(del, "delegation_integrated", payload);
            return true;
        });
    }

    /**
     * Interrupts all non-terminal delegations belonging to a parent run while
     * preserving active isolated worktree metadata.
     *
     * @param parentRunId parent ChatRun ID
     * @return number of interrupted delegations
     */
    @Transactional
    public int interruptByParentRun(String parentRunId) {
        int count = 0;
        synchronized (lock(parentRunId)) {
            Instant now = clock.instant();
            for (AgentDelegation del : delegationRepository.findByParentRunId(parentRunId)) {
                if (del.interrupt("服务重启后无法确认角色 agent 存活", now)) {
                    delegationRepository.update(del);
                    emitEventSafely(del, "delegation_result", resultPayload(del));
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * Interrupts a single orphaned delegation while preserving worktree metadata.
     *
     * @param delegationId delegation ID
     * @return {@code true} if transitioned to {@code INTERRUPTED}
     */
    @Transactional
    public boolean interruptOrphanDelegation(String delegationId) {
        Instant now = clock.instant();
        AgentDelegation updated = mutateWithRetry(delegationId, del -> {
            if (!del.interrupt("服务重启后无法确认角色 agent 存活", now)) {
                return false;
            }
            emitEventSafely(del, "delegation_result", resultPayload(del));
            return true;
        });
        return updated != null && updated.getFailureCode() != null
                && AgentDelegation.FAILURE_RESTART_INTERRUPTED.equals(updated.getFailureCode());
    }

    private AgentDelegation mutateWithRetry(String delegationId, Function<AgentDelegation, Boolean> mutator) {
        Optional<AgentDelegation> initial = delegationRepository.findById(delegationId);
        if (initial.isEmpty()) {
            throw new IllegalStateException("Delegation not found: " + delegationId);
        }
        String parentRunId = initial.get().getParentRunId();
        synchronized (lock(parentRunId)) {
            for (int attempt = 0; attempt < MAX_OPTIMISTIC_RETRIES; attempt++) {
                AgentDelegation current = delegationRepository.findById(delegationId)
                        .orElseThrow(() -> new IllegalStateException("Delegation not found: " + delegationId));
                if (!mutator.apply(current)) {
                    return current;
                }
                try {
                    delegationRepository.update(current);
                    return current;
                } catch (IllegalStateException stale) {
                    if (attempt == MAX_OPTIMISTIC_RETRIES - 1) {
                        throw stale;
                    }
                }
            }
            throw new IllegalStateException("Failed to update delegation after retries: " + delegationId);
        }
    }

    private DelegationIntegrationStatus nextIntegrationAfterCleanup(
            DelegationIntegrationStatus current,
            DelegationCleanupStatus cleanup) {
        if (cleanup == DelegationCleanupStatus.CLEANED
                && (current == DelegationIntegrationStatus.UNMERGED
                || current == DelegationIntegrationStatus.CONFLICT)) {
            return DelegationIntegrationStatus.DISCARDED;
        }
        return current;
    }

    private Map<String, Object> basePayload(AgentDelegation del) {
        SubAgentSnapshotCodec.ExecutionSnapshot snapshot =
                snapshotCodec.readSnapshot(del.getSnapshotJson());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("delegationId", del.getId());
        payload.put("agentId", del.getAgentId());
        payload.put("mentionName", snapshot.mentionName());
        payload.put("displayName", snapshot.displayName());
        payload.put("revision", del.getRevision());
        payload.put("sequenceNo", del.getSequenceNo());
        payload.put("resumedFromId", del.getResumedFromId());
        payload.put("workspaceMode", del.getWorkspaceMode().name());
        payload.put("status", del.getStatus().name());
        payload.put("integrationStatus", del.getIntegrationStatus().name());
        payload.put("cleanupStatus", del.getCleanupStatus().name());
        return payload;
    }

    private Map<String, Object> statusPayload(AgentDelegation del) {
        Map<String, Object> payload = basePayload(del);
        payload.put("worktree", worktreeCodec.readWorktree(del.getWorktreeJson()));
        return payload;
    }

    private Map<String, Object> resultPayload(AgentDelegation del) {
        Map<String, Object> payload = basePayload(del);
        payload.put("output", del.getOutputText());
        payload.put("worktree", worktreeCodec.readWorktree(del.getWorktreeJson()));
        payload.put("failureCode", del.getFailureCode());
        payload.put("publicError", del.getPublicError());
        return payload;
    }

    private void emitEvent(AgentDelegation del, String type, Map<String, Object> payload) {
        try {
            lifecycleService.append(ChatRunId.of(del.getParentRunId()), type, MAPPER.writeValueAsString(payload));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize delegation event: " + type, ex);
        }
    }

    private void emitEventSafely(AgentDelegation del, String type, Map<String, Object> payload) {
        try {
            emitEvent(del, type, payload);
        } catch (RuntimeException ex) {
            LOG.warn("delegation-event-emit-failed delegationId={} type={} reason={}",
                    del.getId(), type, ex.getMessage());
        }
    }

    private Object lock(String parentRunId) {
        return runLocks.computeIfAbsent(parentRunId, ignored -> new Object());
    }
}
