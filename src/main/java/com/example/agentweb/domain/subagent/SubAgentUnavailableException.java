package com.example.agentweb.domain.subagent;

/**
 * 子 agent 未发布、停用、无授权或版本不存在。
 *
 * @author alex
 * @since 2026-11-07
 */
public final class SubAgentUnavailableException extends RuntimeException {

    public SubAgentUnavailableException(String id) {
        super("sub-agent is unavailable: " + id);
    }
}
