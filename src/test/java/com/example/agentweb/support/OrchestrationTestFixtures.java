package com.example.agentweb.support;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.ExecutionIdentity;
import com.example.agentweb.app.runtime.port.HistoryDelivery;
import com.example.agentweb.app.runtime.port.PromptPayload;
import com.example.agentweb.app.runtime.port.RuntimeLimits;
import com.example.agentweb.app.runtime.port.RuntimeSelection;
import com.example.agentweb.app.runtime.port.RuntimeVersionPolicy;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;

/**
 * Shared test fixture builder for orchestration unit and security tests.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public final class OrchestrationTestFixtures {

    private static final long DEFAULT_TIMEOUT_SECONDS = 5L;
    private static final long DEFAULT_MAX_OUTPUT_BYTES = 1024L * 1024L;

    private OrchestrationTestFixtures() {
    }

    /**
     * Builds a read-only Codex execution plan rooted at {@code repo}.
     *
     * @param executionId execution identifier
     * @param repo        real repository root directory
     * @return immutable read-only execution plan
     */
    public static AgentExecutionPlan readOnlyPlan(String executionId, Path repo) {
        String prompt = "perform the bounded orchestration task";
        String root = repo.toString();
        ResolvedCapabilityBinding binding = ResolvedCapabilityBinding.resolve(
                "policy@1", "default", "1.0.0",
                CanonicalHashing.sha256("profile"),
                Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), "codex");
        return new AgentExecutionPlan(
                new ExecutionIdentity(executionId, "alice", "chat:sess-1"),
                new RuntimeSelection(AgentType.CODEX, RuntimeVersionPolicy.configured()),
                new PromptPayload(prompt, CanonicalHashing.sha256(prompt), HistoryDelivery.PROMPT_PREFIX),
                new WorkspaceLayout(root, Collections.singletonList(root),
                        Collections.emptyList(), SandboxMode.READ_ONLY),
                binding,
                new RuntimeLimits(Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS), DEFAULT_MAX_OUTPUT_BYTES));
    }
}
