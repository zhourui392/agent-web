package com.example.agentweb.domain.subagent;

/**
 * 单项子 agent 调用状态。
 *
 * @author alex
 * @since 2026-11-07
 */
public enum SubAgentInvocationStatus {
    PENDING,
    RUNNING,
    CANCEL_REQUESTED,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    INTERRUPTED;

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED
                || this == INTERRUPTED;
    }

    public boolean canStart() {
        return this == PENDING;
    }
}
