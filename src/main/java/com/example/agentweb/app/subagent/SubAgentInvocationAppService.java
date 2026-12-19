package com.example.agentweb.app.subagent;

import com.example.agentweb.app.runtime.port.AgentExecutionGateway;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.chat.ChatSession;
import com.example.agentweb.domain.chat.SessionRepository;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.subagent.SubAgentInvocation;
import com.example.agentweb.domain.subagent.SubAgentInvocationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 子调用读取与单项/整轮停止用例。
 *
 * @author alex
 * @since 2026-11-07
 */
@Service
public class SubAgentInvocationAppService {

    private final SubAgentInvocationRepository invocationRepository;
    private final ChatRunRepository runRepository;
    private final SessionRepository sessionRepository;
    private final CurrentUserProvider currentUserProvider;
    private final SubAgentBatchRunCoordinator coordinator;
    private final AgentExecutionGateway executionGateway;
    private final SubAgentSnapshotCodec snapshotCodec;

    public SubAgentInvocationAppService(
            SubAgentInvocationRepository invocationRepository,
            ChatRunRepository runRepository,
            SessionRepository sessionRepository,
            CurrentUserProvider currentUserProvider,
            SubAgentBatchRunCoordinator coordinator,
            AgentExecutionGateway executionGateway,
            SubAgentSnapshotCodec snapshotCodec) {
        this.invocationRepository = invocationRepository;
        this.runRepository = runRepository;
        this.sessionRepository = sessionRepository;
        this.currentUserProvider = currentUserProvider;
        this.coordinator = coordinator;
        this.executionGateway = executionGateway;
        this.snapshotCodec = snapshotCodec;
    }

    @Transactional(readOnly = true)
    public List<SubAgentInvocationView> list(String runId) {
        requireOrdinaryRun(runId);
        return views(runId);
    }

    private List<SubAgentInvocationView> views(String runId) {
        List<SubAgentInvocationView> result = new ArrayList<SubAgentInvocationView>();
        for (SubAgentInvocation invocation : invocationRepository.findByRunId(runId)) {
            SubAgentSnapshotCodec.ExecutionSnapshot snapshot =
                    snapshotCodec.readSnapshot(invocation.getSnapshotJson());
            result.add(new SubAgentInvocationView(
                    invocation.getId(), invocation.getAgentId(), snapshot.mentionName(),
                    snapshot.displayName(), invocation.getRevision(), invocation.getOrdinal(),
                    invocation.getStatus().name(), invocation.getOutputText(),
                    invocation.getFailureCode(), invocation.getPublicError(),
                    invocation.getStartedAt(), invocation.getFinishedAt()));
        }
        return result;
    }

    @Transactional
    public SubAgentInvocationView stop(String runId, String invocationId) {
        requireOrdinaryRun(runId);
        return stopAuthorized(runId, invocationId);
    }

    private SubAgentInvocationView stopAuthorized(
            String runId, String invocationId) {
        SubAgentInvocation invocation = invocationRepository.findById(invocationId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "sub-agent invocation is unavailable"));
        if (!invocation.getRunId().equals(runId)) {
            throw new IllegalArgumentException("sub-agent invocation does not belong to the run");
        }
        coordinator.requestCancellation(invocationId)
                .ifPresent(executionGateway::requestStop);
        return views(runId).stream()
                .filter(value -> value.invocationId().equals(invocationId))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "sub-agent invocation disappeared"));
    }

    @Transactional
    public void stopAll(String runId) {
        for (SubAgentInvocation invocation : invocationRepository.findByRunId(runId)) {
            Optional<RuntimeHandle> handle = coordinator.requestCancellation(
                    invocation.getId());
            handle.ifPresent(executionGateway::requestStop);
        }
    }

    private ChatRun requireAuthorizedRun(String runId) {
        ChatRun run = runRepository.findById(ChatRunId.of(runId))
                .orElseThrow(() -> new IllegalArgumentException("chat run is unavailable"));
        ChatSession session = sessionRepository.findById(run.getSessionId());
        if (session == null) {
            throw new IllegalArgumentException("chat session is unavailable");
        }
        String currentUserId = currentUserProvider.currentUserId();
        if (session.getUserId() == null || currentUserId == null
                || !session.getUserId().equals(currentUserId)) {
            throw new IllegalArgumentException("chat run is unavailable");
        }
        return run;
    }

    private void requireOrdinaryRun(String runId) {
        requireAuthorizedRun(runId).requireOrdinaryChat();
    }

    public record SubAgentInvocationView(
            String invocationId,
            String agentId,
            String mentionName,
            String displayName,
            int revision,
            int ordinal,
            String status,
            String output,
            String failureCode,
            String publicError,
            java.time.Instant startedAt,
            java.time.Instant finishedAt) {
    }
}
