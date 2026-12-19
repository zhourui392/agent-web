package com.example.agentweb.app.runtime;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.RunOrigin;

import java.util.List;

/**
 * 装配普通聊天执行计划并拒绝历史运行来源。
 *
 * @author alex
 * @since 2026-08-01
 */
public final class ExecutionPlanProviderRegistry {

    private final ExecutionPlanProvider chatProvider;

    public ExecutionPlanProviderRegistry(List<ExecutionPlanProvider> providers) {
        if (providers == null) {
            throw new IllegalArgumentException("execution plan providers must not be null");
        }
        if (providers.size() != 1 || providers.getFirst() == null
                || !providers.getFirst().supports(RunOrigin.CHAT)) {
            throw new IllegalStateException(
                    "ordinary chat must have exactly one execution plan provider");
        }
        this.chatProvider = providers.getFirst();
    }

    public AgentExecutionPlan prepare(ChatRun run) {
        if (run == null) {
            throw new IllegalArgumentException("chat run must not be null");
        }
        run.requireOrdinaryChat();
        return chatProvider.prepare(run);
    }
}
