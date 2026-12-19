package com.example.agentweb.domain.subagent;

/**
 * 子 agent 配置已被其他管理员修改。
 *
 * @author alex
 * @since 2026-11-07
 */
public final class SubAgentVersionConflictException extends RuntimeException {

    public SubAgentVersionConflictException(String id) {
        super("sub-agent version conflict: " + id);
    }
}
