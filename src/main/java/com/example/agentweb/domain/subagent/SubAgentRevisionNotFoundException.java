package com.example.agentweb.domain.subagent;

/**
 * 子 agent 发布版本不存在。
 *
 * @author alex
 * @since 2026-11-07
 */
public final class SubAgentRevisionNotFoundException extends RuntimeException {

    public SubAgentRevisionNotFoundException(String id, int revision) {
        super("sub-agent revision is unavailable: " + id + "@" + revision);
    }
}
