package com.example.agentweb.app.subagent;

import com.example.agentweb.app.chatrun.ChatRunLauncher;
import com.example.agentweb.app.runtime.ExecutionPlanProviderRegistry;
import com.example.agentweb.app.runtime.port.AgentExecutionGateway;
import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.RuntimeEvent;
import com.example.agentweb.app.runtime.port.RuntimeEventSink;
import com.example.agentweb.app.runtime.port.RuntimeEventType;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeObservation;
import com.example.agentweb.app.runtime.port.RuntimeState;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.chatrun.ChatRunStatus;
import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentInvocation;
import com.example.agentweb.domain.subagent.SubAgentInvocationRepository;
import com.example.agentweb.domain.subagent.SubAgentInvocationStatus;
import com.example.agentweb.domain.subagent.SubAgentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * 根据父 Run 是否存在子调用批次选择原路径或并行子 agent 路径。
 *
 * @author alex
 * @since 2026-11-07
 */
public final class SubAgentAwareChatRunLauncher implements ChatRunLauncher {

    private static final Logger LOG =
            LoggerFactory.getLogger(SubAgentAwareChatRunLauncher.class);

    private final ChatRunLauncher ordinaryLauncher;
    private final ChatRunRepository runRepository;
    private final SubAgentRepository definitionRepository;
    private final SubAgentInvocationRepository invocationRepository;
    private final ExecutionPlanProviderRegistry planProviderRegistry;
    private final SubAgentExecutionPlanFactory planFactory;
    private final SubAgentBatchRunCoordinator coordinator;
    private final AgentExecutionGateway executionGateway;
    private final Executor executor;

    public SubAgentAwareChatRunLauncher(
            ChatRunLauncher ordinaryLauncher,
            ChatRunRepository runRepository,
            SubAgentRepository definitionRepository,
            SubAgentInvocationRepository invocationRepository,
            ExecutionPlanProviderRegistry planProviderRegistry,
            SubAgentExecutionPlanFactory planFactory,
            SubAgentBatchRunCoordinator coordinator,
            AgentExecutionGateway executionGateway,
            Executor executor) {
        this.ordinaryLauncher = Objects.requireNonNull(ordinaryLauncher, "ordinaryLauncher");
        this.runRepository = Objects.requireNonNull(runRepository, "runRepository");
        this.definitionRepository = Objects.requireNonNull(
                definitionRepository, "definitionRepository");
        this.invocationRepository = Objects.requireNonNull(
                invocationRepository, "invocationRepository");
        this.planProviderRegistry = Objects.requireNonNull(
                planProviderRegistry, "planProviderRegistry");
        this.planFactory = Objects.requireNonNull(planFactory, "planFactory");
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator");
        this.executionGateway = Objects.requireNonNull(
                executionGateway, "executionGateway");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    @Override
    public void launch(ChatRunId runId) {
        if (!invocationRepository.existsBatch(runId.getValue())) {
            ordinaryLauncher.launch(runId);
            return;
        }
        executor.execute(() -> execute(runId));
    }

    private void execute(ChatRunId runId) {
        try {
            ChatRun run = runRepository.findById(runId).orElseThrow(
                    () -> new IllegalStateException("parent chat run is unavailable"));
            if (run.isTerminal()) {
                return;
            }
            if (run.getStatus() == ChatRunStatus.CANCEL_REQUESTED) {
                coordinator.cancelPending(runId.getValue());
                return;
            }
            coordinator.interruptRunning(runId.getValue());
            AgentExecutionPlan parentPlan = planProviderRegistry.prepare(run);
            List<SubAgentInvocation> invocations =
                    invocationRepository.findByRunId(runId.getValue());
            int started = 0;
            for (SubAgentInvocation invocation : invocations) {
                if (invocation.getStatus().isTerminal()) {
                    continue;
                }
                if (invocation.getStatus() == SubAgentInvocationStatus.RUNNING
                        || invocation.getStatus() == SubAgentInvocationStatus.CANCEL_REQUESTED) {
                    continue;
                }
                if (!canStart(invocation, parentPlan)) {
                    coordinator.recordStartFailure(invocation.getId(),
                            "子 agent 已停用、撤权或配置不可用");
                    continue;
                }
                if (startInvocation(invocation, parentPlan)) {
                    started++;
                }
            }
            if (started == 0) {
                coordinator.cancelPending(runId.getValue());
            }
        } catch (RuntimeException failure) {
            LOG.error("sub-agent-batch-launch-failed runId={}", runId.getValue(), failure);
            coordinator.interruptRunning(runId.getValue());
        }
    }

    private boolean canStart(SubAgentInvocation invocation, AgentExecutionPlan parentPlan) {
        SubAgentDefinition definition = definitionRepository.findById(invocation.getAgentId())
                .orElse(null);
        if (definition == null
                || !definition.isAvailableTo(parentPlan.getExecutionIdentity().getOwnerId())) {
            return false;
        }
        return !definition.requireRevision(invocation.getRevision())
                .getConfigurationHash().isBlank();
    }

    private boolean startInvocation(SubAgentInvocation invocation,
                                    AgentExecutionPlan parentPlan) {
        DeferredSubAgentEventSink sink = new DeferredSubAgentEventSink(
                invocation.getId(), executionGateway, coordinator);
        RuntimeHandle handle;
        try {
            AgentExecutionPlan plan = planFactory.create(parentPlan, invocation);
            handle = Objects.requireNonNull(executionGateway.start(plan, sink),
                    "sub-agent Runtime Handle");
            coordinator.markStarted(invocation.getId(), handle);
            sink.activate(handle);
            ChatRun current = runRepository.findById(ChatRunId.of(invocation.getRunId()))
                    .orElse(null);
            if (current != null && current.requiresRuntimeStopAfterHandleBinding()) {
                executionGateway.requestStop(handle);
            }
            return true;
        } catch (RuntimeException failure) {
            sink.reject();
            LOG.error("sub-agent-start-failed runId={} invocationId={}",
                    invocation.getRunId(), invocation.getId(), failure);
            coordinator.recordStartFailure(invocation.getId(), "子 agent 启动失败");
            return false;
        }
    }

    private static final class DeferredSubAgentEventSink implements RuntimeEventSink {

        private final String invocationId;
        private final AgentExecutionGateway gateway;
        private final SubAgentBatchRunCoordinator coordinator;
        private final List<RuntimeEvent> pending = new ArrayList<RuntimeEvent>();
        private RuntimeHandle handle;
        private boolean rejected;

        private DeferredSubAgentEventSink(String invocationId,
                                          AgentExecutionGateway gateway,
                                          SubAgentBatchRunCoordinator coordinator) {
            this.invocationId = invocationId;
            this.gateway = gateway;
            this.coordinator = coordinator;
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
            handle = activeHandle;
            List<RuntimeEvent> events = new ArrayList<RuntimeEvent>(pending);
            pending.clear();
            for (RuntimeEvent event : events) {
                process(event);
            }
        }

        private synchronized void reject() {
            rejected = true;
            pending.clear();
        }

        private void process(RuntimeEvent event) {
            switch (event.getType()) {
                case STARTED:
                case DIAGNOSTIC:
                case STOP_REQUESTED:
                    return;
                case OUTPUT:
                    coordinator.appendOutput(invocationId,
                            output(event), event.getSequence());
                    return;
                case TERMINATED:
                    RuntimeObservation observation = gateway.observe(handle);
                    if (observation.getState() == RuntimeState.TERMINATED
                            && observation.termination().isPresent()) {
                        coordinator.recordTermination(invocationId, observation,
                                observation.termination().get().getExitCode(),
                                observation.termination().get().getReason());
                    } else {
                        coordinator.recordStartFailure(invocationId,
                                "子 agent 终态无法确认");
                    }
                    return;
                default:
                    throw new IllegalArgumentException("unsupported Runtime event");
            }
        }

        private String output(RuntimeEvent event) {
            return event.assistantText().orElse(event.getSafePayload());
        }
    }
}
