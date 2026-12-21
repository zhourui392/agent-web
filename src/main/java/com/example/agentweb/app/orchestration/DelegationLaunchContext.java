package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.runtime.port.RuntimeLimits;
import com.example.agentweb.app.runtime.port.RuntimeVersionPolicy;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.domain.orchestration.DelegationWorkspaceMode;
import lombok.Builder;

import java.time.Duration;
import java.util.Collections;

/**
 * Neutral launch context decoupling child {@code AgentExecutionPlan} construction from
 * in-memory leases for {@code STATE_MACHINE} execution.
 *
 * @param ownerId                     owning user ID
 * @param planId                      orchestration plan ID (nullable for legacy MCP)
 * @param parentRunId                 parent ChatRun ID (nullable for state machine)
 * @param conversationId              optional originating conversation ID
 * @param userMessageId               originating message ID ({@code -1L} when absent)
 * @param originReference             origin reference prefix for audit attribution
 * @param workingDir                  primary repository working directory
 * @param workspaceLayout             optional prebuilt parent workspace layout
 * @param runtimeVersionPolicy        runtime version constraint (defaults to configured)
 * @param maxOutputBytes              maximum captured child stdout bytes
 * @param workspaceMode               delegation workspace mode
 * @param laneId                      optional provisioned lane ID
 * @param unitId                      optional atomic task unit ID
 * @param stagePhase                  optional workflow stage phase
 * @param attemptNo                   1-based attempt number
 * @param maxDelegationTimeoutSeconds hard execution timeout in seconds
 * @author zhourui
 * @since 2026-12-20
 */
@Builder
public record DelegationLaunchContext(
        String ownerId,
        String planId,
        String parentRunId,
        String conversationId,
        long userMessageId,
        String originReference,
        String workingDir,
        WorkspaceLayout workspaceLayout,
        RuntimeVersionPolicy runtimeVersionPolicy,
        long maxOutputBytes,
        DelegationWorkspaceMode workspaceMode,
        String laneId,
        String unitId,
        String stagePhase,
        int attemptNo,
        int maxDelegationTimeoutSeconds) {

    private static final long DEFAULT_MAX_OUTPUT_BYTES = 262_144L;
    private static final int DEFAULT_TIMEOUT_SECONDS = 600;
    private static final long NO_MESSAGE_ID = -1L;

    /** Normalizes optional defaults and enforces required invariants. */
    public DelegationLaunchContext {
        ownerId = requireText(ownerId, "ownerId");
        workingDir = requireText(workingDir, "workingDir");
        if (planId == null && parentRunId == null) {
            throw new IllegalArgumentException("Either planId or parentRunId must be set");
        }
        originReference = resolveOrigin(originReference, planId, parentRunId);
        userMessageId = Math.max(NO_MESSAGE_ID, userMessageId);
        runtimeVersionPolicy = runtimeVersionPolicy == null
                ? RuntimeVersionPolicy.configured() : runtimeVersionPolicy;
        maxOutputBytes = positiveOrDefault(maxOutputBytes, DEFAULT_MAX_OUTPUT_BYTES);
        workspaceMode = workspaceMode == null ? DelegationWorkspaceMode.READ_ONLY : workspaceMode;
        attemptNo = (int) positiveOrDefault(attemptNo, 1L);
        maxDelegationTimeoutSeconds = (int) positiveOrDefault(maxDelegationTimeoutSeconds, DEFAULT_TIMEOUT_SECONDS);
        workspaceLayout = workspaceLayout != null ? workspaceLayout : defaultReadOnlyLayout(workingDir);
    }

    /**
     * Builds the runtime timeout and output limits value object.
     *
     * @return immutable runtime limits
     */
    public RuntimeLimits toRuntimeLimits() {
        return new RuntimeLimits(Duration.ofSeconds(maxDelegationTimeoutSeconds), maxOutputBytes);
    }

    private static String resolveOrigin(String origin, String planId, String parentRunId) {
        if (origin != null && !origin.isBlank()) {
            return origin.trim();
        }
        return "plan:" + (planId != null ? planId : parentRunId);
    }

    private static long positiveOrDefault(long value, long fallback) {
        return value <= 0L ? fallback : value;
    }

    private static WorkspaceLayout defaultReadOnlyLayout(String root) {
        return new WorkspaceLayout(root, Collections.singletonList(root),
                Collections.emptyList(), SandboxMode.READ_ONLY);
    }

    private static String requireText(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }
}
