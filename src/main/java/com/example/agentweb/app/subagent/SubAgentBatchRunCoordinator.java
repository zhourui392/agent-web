package com.example.agentweb.app.subagent;

import com.example.agentweb.app.chatrun.ChatRunLifecycleService;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeObservation;
import com.example.agentweb.app.runtime.port.RuntimeState;
import com.example.agentweb.app.runtime.port.RuntimeTerminationReason;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.chatrun.ChatRunStatus;
import com.example.agentweb.domain.subagent.SubAgentBatchOutcome;
import com.example.agentweb.domain.subagent.SubAgentInvocation;
import com.example.agentweb.domain.subagent.SubAgentInvocationRepository;
import com.example.agentweb.domain.subagent.SubAgentInvocationStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 持久化并行子调用状态、父事件和整轮终态。
 *
 * @author alex
 * @since 2026-11-07
 */
@Service
public class SubAgentBatchRunCoordinator {

    private static final Logger LOG =
            LoggerFactory.getLogger(SubAgentBatchRunCoordinator.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SubAgentInvocationRepository invocationRepository;
    private final ChatRunRepository runRepository;
    private final ChatRunLifecycleService lifecycleService;
    private final SubAgentSnapshotCodec snapshotCodec;
    private final Clock clock;
    private final ConcurrentMap<String, Object> runLocks =
            new ConcurrentHashMap<String, Object>();

    public SubAgentBatchRunCoordinator(
            SubAgentInvocationRepository invocationRepository,
            ChatRunRepository runRepository,
            ChatRunLifecycleService lifecycleService,
            SubAgentSnapshotCodec snapshotCodec,
            Clock clock) {
        this.invocationRepository = invocationRepository;
        this.runRepository = runRepository;
        this.lifecycleService = lifecycleService;
        this.snapshotCodec = snapshotCodec;
        this.clock = clock;
    }

    @Transactional
    public void markStarted(String invocationId, RuntimeHandle handle) {
        SubAgentInvocation invocation = requireInvocation(invocationId);
        synchronized (lock(invocation.getRunId())) {
            invocation = requireInvocation(invocationId);
            if (invocation.getStatus() == SubAgentInvocationStatus.RUNNING) {
                return;
            }
            if (!invocation.start(writeHandle(handle), clock.instant())) {
                return;
            }
            invocationRepository.update(invocation);
            startParentIfNeeded(ChatRunId.of(invocation.getRunId()));
            appendEvent(invocation, "sub_agent_status",
                    statusPayload(invocation));
        }
    }

    @Transactional
    public void appendOutput(String invocationId, String delta, long runtimeSequence) {
        if (delta == null || delta.isEmpty()) {
            return;
        }
        SubAgentInvocation initial = requireInvocation(invocationId);
        synchronized (lock(initial.getRunId())) {
            SubAgentInvocation invocation = requireInvocation(invocationId);
            if (!invocation.appendOutput(delta)) {
                return;
            }
            invocationRepository.update(invocation);
            Map<String, Object> payload = identityPayload(invocation);
            payload.put("text", delta);
            payload.put("runtimeSequence", Long.valueOf(runtimeSequence));
            appendEvent(invocation, "sub_agent_delta", payload);
        }
    }

    @Transactional
    public void recordTermination(String invocationId, RuntimeObservation observation,
                                  int exitCode, RuntimeTerminationReason reason) {
        SubAgentInvocation initial = requireInvocation(invocationId);
        synchronized (lock(initial.getRunId())) {
            SubAgentInvocation invocation = requireInvocation(invocationId);
            if (invocation.getStatus().isTerminal()) {
                return;
            }
            boolean succeeded = observation.getState() == RuntimeState.TERMINATED
                    && exitCode == 0 && reason == RuntimeTerminationReason.COMPLETED;
            if (reason == RuntimeTerminationReason.REQUESTED_STOP) {
                invocation.cancel(clock.instant());
            } else if (succeeded) {
                invocation.succeed(clock.instant());
            } else {
                invocation.fail(failureCode(reason),
                        publicFailure(reason), clock.instant());
            }
            invocationRepository.update(invocation);
            appendResult(invocation);
            completeBatchIfReady(invocation.getRunId());
        }
    }

    @Transactional
    public void recordStartFailure(String invocationId, String message) {
        SubAgentInvocation initial = requireInvocation(invocationId);
        synchronized (lock(initial.getRunId())) {
            SubAgentInvocation invocation = requireInvocation(invocationId);
            if (invocation.getStatus().isTerminal()) {
                return;
            }
            invocation.fail("SUB_AGENT_START_FAILED",
                    message == null ? "子 agent 启动失败" : message, clock.instant());
            invocationRepository.update(invocation);
            appendResult(invocation);
            completeBatchIfReady(invocation.getRunId());
        }
    }

    @Transactional
    public Optional<RuntimeHandle> requestCancellation(String invocationId) {
        SubAgentInvocation initial = requireInvocation(invocationId);
        synchronized (lock(initial.getRunId())) {
            SubAgentInvocation invocation = requireInvocation(invocationId);
            if (!invocation.requestCancellation(clock.instant())) {
                return readHandle(invocation);
            }
            invocationRepository.update(invocation);
            appendResult(invocation);
            completeBatchIfReady(invocation.getRunId());
            return readHandle(invocation);
        }
    }

    @Transactional
    public void cancelPending(String runId) {
        synchronized (lock(runId)) {
            for (SubAgentInvocation invocation : invocationRepository.findByRunId(runId)) {
                if (invocation.getStatus() == SubAgentInvocationStatus.PENDING
                        && invocation.requestCancellation(clock.instant())) {
                    invocationRepository.update(invocation);
                    appendResult(invocation);
                }
            }
            completeBatchIfReady(runId);
        }
    }

    @Transactional
    public void interruptRunning(String runId) {
        synchronized (lock(runId)) {
            for (SubAgentInvocation invocation : invocationRepository.findByRunId(runId)) {
                if ((invocation.getStatus() == SubAgentInvocationStatus.RUNNING
                        || invocation.getStatus() == SubAgentInvocationStatus.CANCEL_REQUESTED)
                        && invocation.interrupt("服务重启后无法确认子 agent 存活",
                        clock.instant())) {
                    invocationRepository.update(invocation);
                    appendResult(invocation);
                }
            }
            completeBatchIfReady(runId);
        }
    }

    private void startParentIfNeeded(ChatRunId runId) {
        ChatRun run = runRepository.findById(runId)
                .orElseThrow(() -> new IllegalStateException("parent chat run is unavailable"));
        if (run.getStatus() == ChatRunStatus.PENDING) {
            lifecycleService.start(runId);
        }
    }

    private void completeBatchIfReady(String runId) {
        List<SubAgentInvocation> invocations = invocationRepository.findByRunId(runId);
        if (invocations.isEmpty()
                || invocations.stream().anyMatch(value -> !value.getStatus().isTerminal())) {
            return;
        }
        ChatRun run = runRepository.findById(ChatRunId.of(runId))
                .orElseThrow(() -> new IllegalStateException("parent chat run is unavailable"));
        if (run.isTerminal()) {
            return;
        }
        long succeeded = invocations.stream()
                .filter(value -> value.getStatus() == SubAgentInvocationStatus.SUCCEEDED)
                .count();
        long cancelled = invocations.stream()
                .filter(value -> value.getStatus() == SubAgentInvocationStatus.CANCELLED)
                .count();
        long interrupted = invocations.stream()
                .filter(value -> value.getStatus() == SubAgentInvocationStatus.INTERRUPTED)
                .count();
        boolean allSucceeded = succeeded == invocations.size();
        boolean allCancelledWithParentRequest = run.getStatus()
                == ChatRunStatus.CANCEL_REQUESTED
                && cancelled + succeeded == invocations.size()
                && cancelled > 0;
        SubAgentBatchOutcome outcome;
        if (allSucceeded) {
            outcome = SubAgentBatchOutcome.ALL_SUCCEEDED;
        } else if (interrupted > 0) {
            outcome = SubAgentBatchOutcome.INTERRUPTED;
        } else if (allCancelledWithParentRequest) {
            outcome = SubAgentBatchOutcome.CANCELLED;
        } else if (succeeded > 0) {
            outcome = SubAgentBatchOutcome.PARTIAL_SUCCESS;
        } else {
            outcome = SubAgentBatchOutcome.ALL_FAILED;
        }
        String response = composeResponse(invocations);
        invocationRepository.finishBatch(runId, outcome, clock.instant());
        lifecycleService.completeSubAgentBatch(ChatRunId.of(runId), response,
                allSucceeded, outcome == SubAgentBatchOutcome.CANCELLED,
                publicBatchMessage(outcome));
        LOG.info("sub-agent-batch-finished runId={} outcome={} invocationCount={}",
                runId, outcome, invocations.size());
    }

    private String composeResponse(List<SubAgentInvocation> invocations) {
        StringBuilder response = new StringBuilder();
        for (SubAgentInvocation invocation : invocations) {
            SubAgentSnapshotCodec.ExecutionSnapshot snapshot =
                    snapshotCodec.readSnapshot(invocation.getSnapshotJson());
            if (response.length() > 0) {
                response.append("\n\n");
            }
            response.append("## ").append(snapshot.displayName())
                    .append(" @").append(snapshot.mentionName())
                    .append(" · v").append(snapshot.revision()).append('\n')
                    .append(invocation.getOutputText().trim());
            if (!invocation.getStatus().equals(SubAgentInvocationStatus.SUCCEEDED)) {
                response.append("\n\n状态：").append(invocation.getStatus().name());
                if (invocation.getPublicError() != null) {
                    response.append("，").append(invocation.getPublicError());
                }
            }
        }
        return response.toString();
    }

    private void appendResult(SubAgentInvocation invocation) {
        Map<String, Object> payload = identityPayload(invocation);
        payload.put("status", invocation.getStatus().name());
        payload.put("output", invocation.getOutputText());
        payload.put("failureCode", invocation.getFailureCode());
        payload.put("publicError", invocation.getPublicError());
        appendEvent(invocation, "sub_agent_result", payload);
    }

    private Map<String, Object> statusPayload(SubAgentInvocation invocation) {
        Map<String, Object> payload = identityPayload(invocation);
        payload.put("status", invocation.getStatus().name());
        return payload;
    }

    private Map<String, Object> identityPayload(SubAgentInvocation invocation) {
        SubAgentSnapshotCodec.ExecutionSnapshot snapshot =
                snapshotCodec.readSnapshot(invocation.getSnapshotJson());
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("invocationId", invocation.getId());
        payload.put("agentId", invocation.getAgentId());
        payload.put("displayName", snapshot.displayName());
        payload.put("mentionName", snapshot.mentionName());
        payload.put("revision", Integer.valueOf(invocation.getRevision()));
        return payload;
    }

    private void appendEvent(SubAgentInvocation invocation, String type,
                             Map<String, Object> payload) {
        try {
            lifecycleService.append(ChatRunId.of(invocation.getRunId()), type,
                    MAPPER.writeValueAsString(payload));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("sub-agent event could not be serialized", failure);
        }
    }

    private String writeHandle(RuntimeHandle handle) {
        Map<String, String> payload = new LinkedHashMap<String, String>();
        payload.put("executionId", handle.getExecutionId());
        payload.put("handleId", handle.getHandleId());
        try {
            return MAPPER.writeValueAsString(payload);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("sub-agent Runtime Handle could not be serialized", failure);
        }
    }

    private Optional<RuntimeHandle> readHandle(SubAgentInvocation invocation) {
        if (invocation.getRuntimeHandleJson() == null) {
            return Optional.empty();
        }
        try {
            com.fasterxml.jackson.databind.JsonNode node = MAPPER.readTree(
                    invocation.getRuntimeHandleJson());
            return Optional.of(new RuntimeHandle(
                    node.path("executionId").asText(), node.path("handleId").asText()));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("stored sub-agent Runtime Handle is invalid", failure);
        }
    }

    private String failureCode(RuntimeTerminationReason reason) {
        return switch (reason) {
            case TIMEOUT -> "SUB_AGENT_TIMEOUT";
            case OUTPUT_LIMIT -> "SUB_AGENT_OUTPUT_LIMIT";
            case START_FAILURE -> "SUB_AGENT_START_FAILED";
            default -> "SUB_AGENT_EXECUTION_FAILED";
        };
    }

    private String publicFailure(RuntimeTerminationReason reason) {
        return switch (reason) {
            case TIMEOUT -> "子 agent 执行超时";
            case OUTPUT_LIMIT -> "子 agent 输出超过上限";
            case START_FAILURE -> "子 agent 启动失败";
            default -> "子 agent 执行失败";
        };
    }

    private String publicBatchMessage(SubAgentBatchOutcome outcome) {
        return switch (outcome) {
            case PARTIAL_SUCCESS -> "部分子 agent 执行失败，成功结果已保留";
            case ALL_FAILED -> "子 agent 执行失败";
            case INTERRUPTED -> "服务重启后无法确认子 agent 执行结果";
            case CANCELLED -> "子 agent 执行已取消";
            case ALL_SUCCEEDED -> "";
        };
    }

    private Object lock(String runId) {
        return runLocks.computeIfAbsent(runId, ignored -> new Object());
    }

    private SubAgentInvocation requireInvocation(String invocationId) {
        return invocationRepository.findById(invocationId)
                .orElseThrow(() -> new IllegalStateException(
                        "sub-agent invocation is unavailable: " + invocationId));
    }
}
