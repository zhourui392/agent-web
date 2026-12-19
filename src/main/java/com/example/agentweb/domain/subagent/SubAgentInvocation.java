package com.example.agentweb.domain.subagent;

import com.example.agentweb.domain.shared.DomainText;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * 父 Run 内的一次独立子 agent 执行。
 *
 * @author alex
 * @since 2026-11-07
 */
@Getter
public final class SubAgentInvocation {

    public static final int MAX_OUTPUT_CHARACTERS = 1_048_576;

    private final String id;
    private final String runId;
    private final String agentId;
    private final int revision;
    private final int ordinal;
    private final String snapshotJson;
    private SubAgentInvocationStatus status;
    private String outputText;
    private String runtimeHandleJson;
    private String failureCode;
    private String publicError;
    private final Instant createdAt;
    private Instant startedAt;
    private Instant finishedAt;
    private long version;

    public SubAgentInvocation(String id, String runId, String agentId, int revision,
                              int ordinal, String snapshotJson, Instant createdAt) {
        this(id, runId, agentId, revision, ordinal, snapshotJson,
                SubAgentInvocationStatus.PENDING, "", null, null, null,
                createdAt, null, null, 0L);
    }

    private SubAgentInvocation(String id, String runId, String agentId, int revision,
                               int ordinal, String snapshotJson,
                               SubAgentInvocationStatus status, String outputText,
                               String runtimeHandleJson, String failureCode,
                               String publicError, Instant createdAt, Instant startedAt,
                               Instant finishedAt, long version) {
        this.id = DomainText.require(id, "sub-agent invocation id", 160);
        this.runId = DomainText.require(runId, "sub-agent invocation run id", 160);
        this.agentId = DomainText.require(agentId, "sub-agent invocation agent id", 160);
        if (revision < 1 || ordinal < 0) {
            throw new IllegalArgumentException("sub-agent invocation revision or ordinal is invalid");
        }
        this.revision = revision;
        this.ordinal = ordinal;
        this.snapshotJson = DomainText.require(snapshotJson, "sub-agent invocation snapshot", 1_000_000);
        this.status = Objects.requireNonNull(status, "sub-agent invocation status");
        this.outputText = outputText == null ? "" : outputText;
        if (this.outputText.length() > MAX_OUTPUT_CHARACTERS) {
            throw new IllegalArgumentException("sub-agent invocation output exceeds the limit");
        }
        this.runtimeHandleJson = runtimeHandleJson;
        this.failureCode = failureCode;
        this.publicError = publicError;
        this.createdAt = DomainText.requireTime(createdAt, "sub-agent invocation creation time");
        this.startedAt = startedAt;
        this.finishedAt = finishedAt;
        if (version < 0L) {
            throw new IllegalArgumentException("sub-agent invocation version must not be negative");
        }
        this.version = version;
    }

    public static SubAgentInvocation restore(
            String id, String runId, String agentId, int revision, int ordinal,
            String snapshotJson, SubAgentInvocationStatus status, String outputText,
            String runtimeHandleJson, String failureCode, String publicError,
            Instant createdAt, Instant startedAt, Instant finishedAt, long version) {
        return new SubAgentInvocation(id, runId, agentId, revision, ordinal,
                snapshotJson, status, outputText, runtimeHandleJson, failureCode,
                publicError, createdAt, startedAt, finishedAt, version);
    }

    public boolean start(String handleJson, Instant now) {
        if (!status.canStart()) {
            return false;
        }
        this.status = SubAgentInvocationStatus.RUNNING;
        this.runtimeHandleJson = DomainText.require(handleJson,
                "sub-agent runtime handle", 1000);
        this.startedAt = DomainText.requireTime(now, "sub-agent invocation start time");
        version++;
        return true;
    }

    public boolean appendOutput(String delta) {
        if (delta == null || delta.isEmpty() || status.isTerminal()) {
            return false;
        }
        int remaining = MAX_OUTPUT_CHARACTERS - outputText.length();
        if (remaining > 0) {
            outputText += delta.substring(0, Math.min(remaining, delta.length()));
        }
        version++;
        return true;
    }

    public boolean requestCancellation(Instant now) {
        if (status == SubAgentInvocationStatus.PENDING) {
            status = SubAgentInvocationStatus.CANCELLED;
            finishedAt = DomainText.requireTime(now, "sub-agent invocation finish time");
            version++;
            return true;
        }
        if (status == SubAgentInvocationStatus.RUNNING) {
            status = SubAgentInvocationStatus.CANCEL_REQUESTED;
            version++;
            return true;
        }
        return false;
    }

    public boolean succeed(Instant now) {
        if (status.isTerminal() || status == SubAgentInvocationStatus.PENDING) {
            return false;
        }
        status = SubAgentInvocationStatus.SUCCEEDED;
        finishedAt = DomainText.requireTime(now, "sub-agent invocation finish time");
        version++;
        return true;
    }

    public boolean fail(String code, String error, Instant now) {
        if (status.isTerminal()) {
            return false;
        }
        status = SubAgentInvocationStatus.FAILED;
        failureCode = DomainText.require(code, "sub-agent failure code", 120);
        publicError = DomainText.require(error, "sub-agent public error", 1000);
        finishedAt = DomainText.requireTime(now, "sub-agent invocation finish time");
        version++;
        return true;
    }

    public boolean cancel(Instant now) {
        if (status.isTerminal()) {
            return false;
        }
        status = SubAgentInvocationStatus.CANCELLED;
        finishedAt = DomainText.requireTime(now, "sub-agent invocation finish time");
        version++;
        return true;
    }

    public boolean interrupt(String error, Instant now) {
        if (status.isTerminal()) {
            return false;
        }
        status = SubAgentInvocationStatus.INTERRUPTED;
        failureCode = "SERVER_RESTARTED";
        publicError = DomainText.require(error, "sub-agent interrupt message", 1000);
        finishedAt = DomainText.requireTime(now, "sub-agent invocation finish time");
        version++;
        return true;
    }
}
