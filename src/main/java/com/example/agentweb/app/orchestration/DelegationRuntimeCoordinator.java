package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.orchestration.port.DelegationWorktreePort;
import com.example.agentweb.app.orchestration.port.SnapshotWorktreeRequest;
import com.example.agentweb.app.runtime.port.AgentExecutionGateway;
import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.RuntimeEvent;
import com.example.agentweb.app.runtime.port.RuntimeEventSink;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeObservation;
import com.example.agentweb.app.runtime.port.RuntimeSemanticEvent;
import com.example.agentweb.app.runtime.port.RuntimeState;
import com.example.agentweb.app.runtime.port.RuntimeTerminationReason;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import com.example.agentweb.domain.orchestration.DelegationWorktree;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Coordinates live child role subprocesses, capacity leases, session ID capture,
 * output flushing, auto-snapshotting, bounded waiting, and cascade cancellation.
 *
 * <p>Never terminates the parent {@code ChatRun}; only the master agent completes it.</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
public class DelegationRuntimeCoordinator {

    /** Default wait timeout in seconds when omitted by the master agent. */
    public static final int DEFAULT_WAIT_TIMEOUT_SECONDS = 45;
    /** Maximum allowed wait timeout in seconds. */
    public static final int MAX_WAIT_TIMEOUT_SECONDS = 120;

    private static final Logger LOG = LoggerFactory.getLogger(DelegationRuntimeCoordinator.class);
    private static final String MODE_ANY = "ANY";

    private final AgentExecutionGateway executionGateway;
    private final DelegationStateStore stateStore;
    private final DelegationEventBuffer eventBuffer;
    private final DelegationWorktreePort worktreePort;
    private final DelegationWorktreeJsonCodec worktreeCodec;

    private final ConcurrentMap<String, ActiveExecution> activeExecutions = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Set<String>> runDelegations = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, CompletableFuture<AgentDelegation>> completions = new ConcurrentHashMap<>();

    /**
     * Constructs the runtime coordinator.
     *
     * @param executionGateway runtime execution gateway
     * @param stateStore       transactional state store
     * @param eventBuffer      batched output delta buffer
     * @param worktreePort     Git worktree port for auto-snapshotting
     * @param worktreeCodec    worktree/handle JSON codec
     */
    public DelegationRuntimeCoordinator(AgentExecutionGateway executionGateway,
                                        DelegationStateStore stateStore,
                                        DelegationEventBuffer eventBuffer,
                                        DelegationWorktreePort worktreePort,
                                        DelegationWorktreeJsonCodec worktreeCodec) {
        this.executionGateway = executionGateway;
        this.stateStore = stateStore;
        this.eventBuffer = eventBuffer;
        this.worktreePort = worktreePort;
        this.worktreeCodec = worktreeCodec;
    }

    /**
     * Launches a child delegation process and registers its completion future.
     *
     * @param lease         active parent run lease
     * @param delegation    persisted {@code PENDING} delegation
     * @param plan          child execution plan (without orchestration MCP)
     * @param capacityLease acquired global capacity permit
     * @return updated {@code RUNNING} delegation
     */
    public AgentDelegation launch(OrchestrationLease lease,
                                  AgentDelegation delegation,
                                  AgentExecutionPlan plan,
                                  OrchestrationCapacityGuard.Lease capacityLease) {
        String delegationId = delegation.getId();
        CompletableFuture<AgentDelegation> future = new CompletableFuture<>();
        completions.put(delegationId, future);
        DeferredSink sink = new DeferredSink(delegationId, lease.getUserId());
        RuntimeHandle handle;
        try {
            handle = Objects.requireNonNull(executionGateway.start(plan, sink), "delegation handle");
        } catch (RuntimeException ex) {
            sink.reject();
            capacityLease.close();
            AgentDelegation failed = stateStore.completeFailed(
                    delegationId, "DELEGATION_START_FAILED", "角色 agent 启动失败");
            future.complete(failed);
            completions.remove(delegationId, future);
            throw ex;
        }
        ActiveExecution active = new ActiveExecution(lease.getParentRunId(), handle, capacityLease);
        activeExecutions.put(delegationId, active);
        runDelegations.computeIfAbsent(lease.getParentRunId(), ignored -> ConcurrentHashMap.newKeySet())
                .add(delegationId);
        try {
            AgentDelegation running = stateStore.markRunning(delegationId, worktreeCodec.writeHandle(handle));
            sink.activate(handle);
            return running;
        } catch (RuntimeException ex) {
            sink.reject();
            executionGateway.requestStop(handle);
            cleanupActive(delegationId, active);
            AgentDelegation failed = stateStore.completeFailed(
                    delegationId, "DELEGATION_HANDLE_BIND_FAILED", "角色 agent 句柄绑定失败");
            future.complete(failed);
            completions.remove(delegationId, future);
            throw ex;
        }
    }

    /**
     * Waits for one or more delegations until {@code ANY} or {@code ALL} reach a
     * terminal state, or until {@code timeoutSeconds} elapses.
     *
     * @param delegationIds  target delegation IDs
     * @param mode           {@code ANY} or {@code ALL}
     * @param timeoutSeconds bounded wait duration in seconds
     * @return {@code true} if the wait condition completed before timeout
     */
    public boolean await(List<String> delegationIds, String mode, int timeoutSeconds) {
        if (delegationIds == null || delegationIds.isEmpty()) {
            return true;
        }
        boolean anyMode = MODE_ANY.equalsIgnoreCase(mode);
        List<CompletableFuture<AgentDelegation>> pending = collectPendingFutures(delegationIds, anyMode);
        if (pending == null || pending.isEmpty()) {
            return true;
        }
        CompletableFuture<?> barrier = anyMode
                ? CompletableFuture.anyOf(pending.toArray(new CompletableFuture[0]))
                : CompletableFuture.allOf(pending.toArray(new CompletableFuture[0]));
        return awaitBarrier(barrier, normalizeTimeout(timeoutSeconds));
    }

    private List<CompletableFuture<AgentDelegation>> collectPendingFutures(List<String> ids, boolean anyMode) {
        List<CompletableFuture<AgentDelegation>> pending = new ArrayList<>();
        for (String id : ids) {
            CompletableFuture<AgentDelegation> future = completions.get(id);
            if (future != null && !future.isDone()) {
                pending.add(future);
            } else if (anyMode) {
                return null;
            }
        }
        return pending;
    }

    private boolean awaitBarrier(CompletableFuture<?> barrier, int boundedSeconds) {
        try {
            barrier.get(boundedSeconds, TimeUnit.SECONDS);
            return true;
        } catch (TimeoutException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception ex) {
            return true;
        }
    }

    /**
     * Requests stop on a single delegation's active runtime handle if present.
     *
     * @param delegationId delegation ID
     */
    public void stopRunning(String delegationId) {
        ActiveExecution active = activeExecutions.get(delegationId);
        if (active != null) {
            executionGateway.requestStop(active.handle());
        }
    }

    /**
     * Requests cancellation and stops all active delegations belonging to a parent run.
     *
     * @param parentRunId parent ChatRun ID
     */
    public void stopAllForParent(String parentRunId) {
        Set<String> targets = new java.util.LinkedHashSet<>();
        Set<String> ids = runDelegations.get(parentRunId);
        if (ids != null) {
            targets.addAll(ids);
        }
        for (AgentDelegation del : stateStore.findByParentRunId(parentRunId)) {
            if (del.getStatus().isActive()) {
                targets.add(del.getId());
            }
        }
        for (String id : targets) {
            stopQuietly(id);
        }
    }

    /**
     * Returns whether this JVM currently owns a live handle for the delegation.
     *
     * @param delegationId delegation ID
     * @return {@code true} if active in memory
     */
    public boolean isLocallyActive(String delegationId) {
        return activeExecutions.containsKey(delegationId);
    }

    private void stopQuietly(String delegationId) {
        try {
            stateStore.requestStop(delegationId);
        } catch (RuntimeException ex) {
            LOG.warn("delegation-stop-state-failed delegationId={} reason={}",
                    delegationId, ex.getMessage());
        }
        ActiveExecution active = activeExecutions.get(delegationId);
        if (active != null) {
            try {
                executionGateway.requestStop(active.handle());
            } catch (RuntimeException ex) {
                LOG.warn("delegation-stop-handle-failed delegationId={} reason={}",
                        delegationId, ex.getMessage());
            }
        }
    }

    private void finalizeAsync(String delegationId, String userId, RuntimeHandle handle) {
        Thread.ofVirtual().name("delegation-finalize-" + delegationId).start(() -> {
            AgentDelegation terminal = null;
            try {
                eventBuffer.flushNow(delegationId);
                terminal = settleTermination(delegationId, userId, handle);
            } catch (RuntimeException ex) {
                LOG.error("delegation-finalize-failed delegationId={}", delegationId, ex);
                terminal = stateStore.completeFailed(
                        delegationId, "DELEGATION_FINALIZE_FAILED", "角色 agent 收尾失败");
            } finally {
                ActiveExecution active = activeExecutions.get(delegationId);
                cleanupActive(delegationId, active);
                CompletableFuture<AgentDelegation> future = completions.remove(delegationId);
                if (future != null) {
                    future.complete(terminal);
                }
            }
        });
    }

    private AgentDelegation settleTermination(String delegationId, String userId, RuntimeHandle handle) {
        RuntimeObservation observation = executionGateway.observe(handle);
        if (observation.getState() != RuntimeState.TERMINATED || observation.termination().isEmpty()) {
            return stateStore.completeFailed(
                    delegationId, "DELEGATION_TERMINATION_UNAVAILABLE", "角色 agent 终态无法确认");
        }
        RuntimeTerminationReason reason = observation.termination().get().getReason();
        int exitCode = observation.termination().get().getExitCode();
        if (reason == RuntimeTerminationReason.REQUESTED_STOP) {
            return stateStore.completeCancelled(delegationId);
        }
        if (reason == RuntimeTerminationReason.COMPLETED && exitCode == 0) {
            return finalizeSuccessWithSnapshot(delegationId, userId);
        }
        return stateStore.completeFailed(delegationId, failureCode(reason), publicFailure(reason));
    }

    private AgentDelegation finalizeSuccessWithSnapshot(String delegationId, String userId) {
        AgentDelegation del = stateStore.findById(delegationId).orElse(null);
        if (del == null || del.getWorkspaceMode() != DelegationWorkspaceMode.ISOLATED_WRITE) {
            return stateStore.completeSucceeded(delegationId, null);
        }
        DelegationWorktree worktree = worktreeCodec.readWorktree(del.getWorktreeJson());
        if (worktree == null) {
            return stateStore.completeSucceeded(delegationId, null);
        }
        stateStore.markSnapshotting(delegationId);
        String msg = "chore(delegation): auto-snapshot " + delegationId;
        DelegationWorktree updated = worktreePort.snapshot(new SnapshotWorktreeRequest(userId, worktree, msg));
        return stateStore.completeSucceeded(delegationId, updated);
    }

    private void cleanupActive(String delegationId, ActiveExecution active) {
        activeExecutions.remove(delegationId);
        if (active == null) {
            return;
        }
        active.capacityLease().close();
        Set<String> set = runDelegations.get(active.parentRunId());
        if (set != null) {
            set.remove(delegationId);
            if (set.isEmpty()) {
                runDelegations.remove(active.parentRunId(), set);
            }
        }
    }

    private static int normalizeTimeout(int requested) {
        if (requested <= 0) {
            return DEFAULT_WAIT_TIMEOUT_SECONDS;
        }
        return Math.min(requested, MAX_WAIT_TIMEOUT_SECONDS);
    }

    private static String failureCode(RuntimeTerminationReason reason) {
        return switch (reason) {
            case TIMEOUT -> "DELEGATION_TIMEOUT";
            case OUTPUT_LIMIT -> "DELEGATION_OUTPUT_LIMIT";
            case START_FAILURE -> "DELEGATION_START_FAILED";
            default -> "DELEGATION_EXECUTION_FAILED";
        };
    }

    private static String publicFailure(RuntimeTerminationReason reason) {
        return switch (reason) {
            case TIMEOUT -> "角色 agent 执行超时";
            case OUTPUT_LIMIT -> "角色 agent 输出超过上限";
            case START_FAILURE -> "角色 agent 启动失败";
            default -> "角色 agent 执行失败";
        };
    }

    /**
     * Live handle paired with its global semaphore permit.
     *
     * @param parentRunId   parent ChatRun ID
     * @param handle        live runtime handle
     * @param capacityLease semaphore lease
     * @since 2026-12-19
     */
    private record ActiveExecution(String parentRunId,
                                   RuntimeHandle handle,
                                   OrchestrationCapacityGuard.Lease capacityLease) {
    }

    /**
     * Fenced event sink buffering early runtime events until the handle is persisted.
     *
     * @since 2026-12-19
     */
    private final class DeferredSink implements RuntimeEventSink {

        private final String delegationId;
        private final String userId;
        private final List<RuntimeEvent> pending = new ArrayList<>();
        private RuntimeHandle handle;
        private boolean rejected;

        private DeferredSink(String delegationId, String userId) {
            this.delegationId = delegationId;
            this.userId = userId;
        }

        @Override
        public synchronized void onEvent(RuntimeEvent event) {
            if (rejected) {
                return;
            }
            if (handle == null) {
                pending.add(event);
                return;
            }
            process(event);
        }

        private synchronized void activate(RuntimeHandle activeHandle) {
            this.handle = activeHandle;
            List<RuntimeEvent> copy = new ArrayList<>(pending);
            pending.clear();
            for (RuntimeEvent event : copy) {
                process(event);
            }
        }

        private synchronized void reject() {
            this.rejected = true;
            this.pending.clear();
        }

        private void process(RuntimeEvent event) {
            switch (event.getType()) {
                case OUTPUT:
                    captureProviderSession(event);
                    event.assistantChunk().ifPresent(text -> eventBuffer.append(delegationId, text));
                    return;
                case TERMINATED:
                    finalizeAsync(delegationId, userId, handle);
                    return;
                case STARTED:
                case DIAGNOSTIC:
                case STOP_REQUESTED:
                default:
                    return;
            }
        }

        private void captureProviderSession(RuntimeEvent event) {
            for (RuntimeSemanticEvent semantic : event.getSemanticEvents()) {
                if ("provider_session".equals(semantic.getEventType())) {
                    Object rawId = semantic.getData().get("sessionId");
                    if (rawId instanceof String sessionId && !sessionId.isBlank()) {
                        stateStore.recordResumeId(delegationId, sessionId);
                    }
                }
            }
        }
    }
}
