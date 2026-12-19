package com.example.agentweb.domain.subagent;

import com.example.agentweb.domain.shared.DomainText;
import lombok.EqualsAndHashCode;
import lombok.Getter;

/**
 * 对话请求中结构化 selected 子 agent。
 *
 * @author alex
 * @since 2026-11-07
 */
@Getter
@EqualsAndHashCode
public final class SubAgentInvocationTarget {

    private final String agentId;
    private final int revision;

    public SubAgentInvocationTarget(String agentId, int revision) {
        this.agentId = DomainText.require(agentId, "sub-agent target id", 160);
        if (revision < 1) {
            throw new IllegalArgumentException("sub-agent target revision must be positive");
        }
        this.revision = revision;
    }
}
