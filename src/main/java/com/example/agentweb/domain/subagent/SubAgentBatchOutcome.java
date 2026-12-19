package com.example.agentweb.domain.subagent;

/**
 * 一轮多个子 agent 的最终结果。
 *
 * @author alex
 * @since 2026-11-07
 */
public enum SubAgentBatchOutcome {
    ALL_SUCCEEDED,
    PARTIAL_SUCCESS,
    ALL_FAILED,
    CANCELLED,
    INTERRUPTED
}
