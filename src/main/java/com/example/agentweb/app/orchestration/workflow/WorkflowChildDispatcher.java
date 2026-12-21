package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.orchestration.DelegationExecutionPlanFactory;
import com.example.agentweb.app.orchestration.DelegationLaunchContext;
import com.example.agentweb.app.orchestration.OrchestrationCapacityGuard;
import com.example.agentweb.app.orchestration.WorkflowFailureClassifier;
import com.example.agentweb.app.orchestration.WorkflowVerdictParser.WorkflowVerdictParseException;
import com.example.agentweb.app.runtime.port.AgentExecutionGateway;
import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.RuntimeEventType;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeObservation;
import com.example.agentweb.app.runtime.port.RuntimeState;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.AgentDelegationRepository;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentRepository;
import com.example.agentweb.domain.subagent.SubAgentRevision;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Dispatches isolated child role delegations for {@code STATE_MACHINE} stages directly
 * through {@link DelegationLaunchContext} (never using {@code OrchestrationLease}).
 * Supports bounded transient-env backoff retries (D-07) and 1x JSON correction retries (D-04).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowChildDispatcher {

    /** Default scout role for clarify/research. */
    public static final String ROLE_SCOUT = "aiflow-scout";
    /** Default architect role for design and split-tasks. */
    public static final String ROLE_ARCHITECT = "aiflow-architect";
    /** Default independent design reviewer role. */
    public static final String ROLE_DESIGN_REVIEWER = "aiflow-design-reviewer";
    /** Default isolated coding role. */
    public static final String ROLE_CODER = "aiflow-coder-codex";
    /** Default independent code reviewer role. */
    public static final String ROLE_CODE_REVIEWER = "aiflow-code-reviewer";
    /** Default independent verifier role. */
    public static final String ROLE_VERIFIER = "aiflow-verifier";
    /** Default report writer role. */
    public static final String ROLE_ARCHIVIST = "aiflow-archivist";

    private static final int MAX_ENV_RETRIES = 2;
    private static final int DEFAULT_TIMEOUT_SECONDS = 600;

    private final RuntimeDeps runtime;
    private final StorageDeps storage;
    private final Clock clock;

    /**
     * Constructs the workflow child dispatcher.
     *
     * @param executionGateway     runtime execution gateway
     * @param planFactory          delegation execution plan factory
     * @param delegationRepository delegation write repository
     * @param subAgentRepository   sub-agent definition repository
     * @param snapshotCodec        role snapshot codec
     */
    @org.springframework.beans.factory.annotation.Autowired
    public WorkflowChildDispatcher(AgentExecutionGateway executionGateway,
                                   DelegationExecutionPlanFactory planFactory,
                                   AgentDelegationRepository delegationRepository,
                                   SubAgentRepository subAgentRepository,
                                   SubAgentSnapshotCodec snapshotCodec,
                                   ObjectProvider<OrchestrationCapacityGuard> capacityGuardProvider) {
        this(new RuntimeDeps(executionGateway, planFactory,
                        resolveCapacityGuard(capacityGuardProvider), new WorkflowFailureClassifier()),
                new StorageDeps(delegationRepository, subAgentRepository, snapshotCodec),
                Clock.systemUTC());
    }

    private static OrchestrationCapacityGuard resolveCapacityGuard(
            ObjectProvider<OrchestrationCapacityGuard> provider) {
        OrchestrationCapacityGuard shared = provider == null ? null : provider.getIfAvailable();
        return shared != null ? shared : new OrchestrationCapacityGuard(4);
    }

    /**
     * Full constructor used by tests and custom wiring.
     *
     * @param runtime runtime execution dependencies
     * @param storage repository/snapshot dependencies
     * @param clock   wall clock
     */
    public WorkflowChildDispatcher(RuntimeDeps runtime, StorageDeps storage, Clock clock) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Executes a read-only stage prompt, parses stdout with {@code parser}, and performs
     * at most 1 automatic format-correction retry on {@link WorkflowVerdictParseException}.
     *
     * @param request stage execution request
     * @param parser  verdict parser mapping stdout to typed result
     * @param <T>     typed verdict record
     * @return parsed verdict together with raw stdout and delegation ID
     */
    public <T> ParsedStageResult<T> runVerdictStage(StageDispatchRequest request, Function<String, T> parser) {
        ChildRunResult first = runWithEnvRetry(request);
        if (!first.succeeded()) {
            throw new StageExecutionException(first.errorCode(), first.errorSummary(),
                    runtime.failureClassifier().isEnvironmentFailure(first.errorCode(), first.errorSummary()));
        }
        try {
            return new ParsedStageResult<>(first.delegationId(), first.outputText(), parser.apply(first.outputText()));
        } catch (WorkflowVerdictParseException ex) {
            String fixPrompt = WorkflowStagePrompts.correctionRetry(request.prompt(), ex.getViolations());
            StageDispatchRequest retryReq = new StageDispatchRequest(
                    request.plan(), request.stagePhase(), request.roleMention(), fixPrompt,
                    request.workingDir(), request.unitId(), request.attemptNo() + 1, request.workspaceMode());
            ChildRunResult second = runWithEnvRetry(retryReq);
            if (!second.succeeded()) {
                throw new StageExecutionException(second.errorCode(), second.errorSummary(),
                        runtime.failureClassifier().isEnvironmentFailure(second.errorCode(), second.errorSummary()));
            }
            return new ParsedStageResult<>(second.delegationId(), second.outputText(),
                    parser.apply(second.outputText()));
        }
    }

    /**
     * Executes a single child delegation (read-only or isolated write) with bounded
     * transient environment retry without consuming logic rework counters.
     *
     * @param request dispatch request
     * @return child execution result
     */
    public ChildRunResult runWithEnvRetry(StageDispatchRequest request) {
        ChildRunResult last = null;
        for (int retry = 0; retry <= MAX_ENV_RETRIES; retry++) {
            last = executeOnce(request);
            if (last.succeeded()
                    || !runtime.failureClassifier().isEnvironmentFailure(last.errorCode(), last.errorSummary())) {
                return last;
            }
            request.plan().recordRetryAttempt(request.stagePhase(), true);
        }
        return last;
    }

    private ChildRunResult executeOnce(StageDispatchRequest req) {
        SubAgentDefinition role = storage.subAgentRepository().findByMentionName(req.roleMention())
                .orElseThrow(() -> new IllegalStateException("Role not found: " + req.roleMention()));
        SubAgentRevision rev = role.getPublishedRevision();
        if (rev == null) {
            throw new IllegalStateException("Role has no published revision: " + req.roleMention());
        }
        SubAgentDraftConfig cfg = rev.getConfiguration();
        String snapJson = storage.snapshotCodec().writeSnapshot(
                role.getId(), rev.getRevision(),
                cfg.getMentionName(), cfg.getDisplayName(), cfg);
        int seq = storage.delegationRepository().nextSequenceNoForPlan(req.plan().getId());
        String delId = "del-" + UUID.randomUUID();
        AgentDelegation del = AgentDelegation.create(AgentDelegation.DelegationState.builder()
                .id(delId).planId(req.plan().getId()).stagePhase(req.stagePhase())
                .unitId(req.unitId()).attemptNo(req.attemptNo()).laneId(req.plan().getLaneId())
                .agentId(role.getId()).revision(rev.getRevision()).sequenceNo(seq)
                .taskPrompt(req.prompt()).workspaceMode(req.workspaceMode())
                .snapshotJson(snapJson).createdAt(clock.instant()).build());
        storage.delegationRepository().save(del);
        try (OrchestrationCapacityGuard.Lease ignored = runtime.capacityGuard().tryAcquire()) {
            return startAndAwait(req, del);
        } catch (RuntimeException ex) {
            del.fail("DELEGATION_START_FAILED", ex.getMessage(), clock.instant());
            storage.delegationRepository().update(del);
            return new ChildRunResult(delId, false, "", List.of(), "DELEGATION_START_FAILED", ex.getMessage());
        }
    }

    private ChildRunResult startAndAwait(StageDispatchRequest req, AgentDelegation del) {
        DelegationLaunchContext ctx = DelegationLaunchContext.builder()
                .ownerId(req.plan().getOwnerUserId()).planId(req.plan().getId())
                .workingDir(req.workingDir()).workspaceMode(req.workspaceMode())
                .laneId(req.plan().getLaneId()).unitId(req.unitId())
                .stagePhase(req.stagePhase()).attemptNo(req.attemptNo())
                .maxDelegationTimeoutSeconds(DEFAULT_TIMEOUT_SECONDS).build();
        AgentExecutionPlan execPlan = runtime.planFactory().create(ctx, del, null);
        StringBuilder stdout = new StringBuilder();
        CompletableFuture<Void> done = new CompletableFuture<>();
        RuntimeHandle handle = runtime.executionGateway().start(execPlan, event -> {
            if (event.getType() == RuntimeEventType.OUTPUT) {
                event.assistantChunk().ifPresent(stdout::append);
            } else if (event.getType() == RuntimeEventType.TERMINATED) {
                done.complete(null);
            }
        });
        del.markRunning("{\"handle\":\"" + handle.getHandleId() + "\"}", clock.instant());
        storage.delegationRepository().update(del);
        try {
            done.get(Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS).toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception ex) {
            runtime.executionGateway().requestStop(handle);
            del.fail("DELEGATION_TIMEOUT", ex.getMessage(), clock.instant());
            storage.delegationRepository().update(del);
            return new ChildRunResult(del.getId(), false, stdout.toString(),
                    List.of(), "DELEGATION_TIMEOUT", ex.getMessage());
        }
        return settle(del, handle, stdout.toString());
    }

    private ChildRunResult settle(AgentDelegation del, RuntimeHandle handle, String stdout) {
        RuntimeObservation obs = runtime.executionGateway().observe(handle);
        if (obs.getState() == RuntimeState.TERMINATED && obs.termination().isPresent()
                && obs.termination().get().getExitCode() == 0) {
            del.appendOutput(stdout);
            del.succeed(null, clock.instant());
            storage.delegationRepository().update(del);
            return new ChildRunResult(del.getId(), true, stdout, List.of(), null, null);
        }
        String code = "DELEGATION_EXECUTION_FAILED";
        String err = "Child agent exited unsuccessfully";
        del.appendOutput(stdout);
        del.fail(code, err, clock.instant());
        storage.delegationRepository().update(del);
        return new ChildRunResult(del.getId(), false, stdout, List.of(), code, err);
    }

    /** Runtime execution dependency bundle.
     * @param executionGateway runtime gateway
     * @param planFactory plan factory
     * @param capacityGuard host semaphore
     * @param failureClassifier dual-track classifier
     * @since 2026-12-20 */
    public record RuntimeDeps(
            AgentExecutionGateway executionGateway,
            DelegationExecutionPlanFactory planFactory,
            OrchestrationCapacityGuard capacityGuard,
            WorkflowFailureClassifier failureClassifier) {
    }

    /** Persistence dependency bundle.
     * @param delegationRepository delegation repo
     * @param subAgentRepository sub-agent repo
     * @param snapshotCodec snapshot codec
     * @since 2026-12-20 */
    public record StorageDeps(
            AgentDelegationRepository delegationRepository,
            SubAgentRepository subAgentRepository,
            SubAgentSnapshotCodec snapshotCodec) {
    }

    /** Stage dispatch parameters.
     * @param plan owning plan
     * @param stagePhase stage phase name
     * @param roleMention role mention name
     * @param prompt prompt text
     * @param workingDir execution working directory
     * @param unitId optional unit ID
     * @param attemptNo 1-based attempt number
     * @param workspaceMode READ_ONLY or ISOLATED_WRITE
     * @since 2026-12-20 */
    public record StageDispatchRequest(
            OrchestrationPlan plan, String stagePhase, String roleMention, String prompt,
            String workingDir, String unitId, int attemptNo, DelegationWorkspaceMode workspaceMode) {
    }

    /** Result of a single child execution.
     * @param delegationId persisted delegation ID
     * @param succeeded whether execution succeeded
     * @param outputText captured stdout
     * @param scopeViolations violating file paths if any
     * @param errorCode failure code when unsuccessful
     * @param errorSummary human-readable failure summary
     * @since 2026-12-20 */
    public record ChildRunResult(
            String delegationId, boolean succeeded, String outputText,
            List<String> scopeViolations, String errorCode, String errorSummary) {
    }

    /** Result of a parsed verdict stage execution.
     * @param delegationId delegation ID
     * @param outputText raw stdout
     * @param verdict parsed typed verdict
     * @param <T> verdict type
     * @since 2026-12-20 */
    public record ParsedStageResult<T>(String delegationId, String outputText, T verdict) {
    }

    /** Runtime exception surfacing stage execution failures.
     * @author zhourui
     * @since 2026-12-20 */
    public static final class StageExecutionException extends RuntimeException {
        private final String errorCode;
        private final boolean environmentFailure;

        /** Constructs exception.
         * @param errorCode machine code
         * @param message summary
         * @param environmentFailure true if transient env failure */
        public StageExecutionException(String errorCode, String message, boolean environmentFailure) {
            super(message);
            this.errorCode = errorCode;
            this.environmentFailure = environmentFailure;
        }

        /** @return machine error code */
        public String getErrorCode() { return errorCode; }
        /** @return whether transient environment failure */
        public boolean isEnvironmentFailure() { return environmentFailure; }
    }
}
