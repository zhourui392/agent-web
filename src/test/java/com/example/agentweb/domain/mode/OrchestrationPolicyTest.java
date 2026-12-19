package com.example.agentweb.domain.mode;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link OrchestrationPolicy} 不变量、边界值与 Jackson 序列化测试。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class OrchestrationPolicyTest {

    private static final int CONCURRENT_FOUR = 4;
    private static final int TOTAL_TEN = 10;
    private static final int TIMEOUT_SIX_HUNDRED = 600;
    private static final int CONCURRENT_TOO_HIGH = 7;
    private static final int TOTAL_TOO_LOW = 2;
    private static final int TIMEOUT_TOO_LOW = 29;
    private static final int TIMEOUT_TOO_HIGH = 7201;

    @Test
    void defaultsAndJacksonRoundTripPreserveValues() throws Exception {
        OrchestrationPolicy policy = OrchestrationPolicy.builder()
                .enabled(true)
                .roleScopeMode(OrchestrationPolicy.RoleScopeMode.ALLOW_LIST)
                .allowedAgentIds(Set.of("agent-b", "agent-a"))
                .maxConcurrentDelegations(CONCURRENT_FOUR)
                .maxTotalDelegations(TOTAL_TEN)
                .maxDelegationTimeoutSeconds(TIMEOUT_SIX_HUNDRED)
                .integrationMode(OrchestrationPolicy.IntegrationMode.MANUAL_REVIEW)
                .build();

        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(policy);
        OrchestrationPolicy restored = mapper.readValue(json, OrchestrationPolicy.class);

        assertEquals(policy, restored);
        assertTrue(restored.isRoleAllowed("agent-a"));
        assertTrue(restored.isRoleAllowed("agent-b"));
        assertFalse(restored.isRoleAllowed("agent-c"));
    }

    @Test
    void disabledOrAllGrantedScopeRulesWork() {
        OrchestrationPolicy disabled = OrchestrationPolicy.builder().enabled(false).build();
        assertFalse(disabled.isRoleAllowed("any-agent"));
        assertEquals(OrchestrationPolicy.DEFAULT_MAX_CONCURRENT_DELEGATIONS,
                disabled.getMaxConcurrentDelegations());
        assertEquals(OrchestrationPolicy.DEFAULT_MAX_TOTAL_DELEGATIONS,
                disabled.getMaxTotalDelegations());
        assertEquals(OrchestrationPolicy.DEFAULT_MAX_TIMEOUT_SECONDS,
                disabled.getMaxDelegationTimeoutSeconds());
        assertEquals(OrchestrationPolicy.IntegrationMode.AUTO_INTEGRATE_NO_PUSH,
                disabled.getIntegrationMode());

        OrchestrationPolicy allGranted = OrchestrationPolicy.builder().enabled(true).build();
        assertTrue(allGranted.isRoleAllowed("any-agent"));
        assertFalse(allGranted.isRoleAllowed(" "));
    }

    @Test
    void rejectsOutOfRangeLimitsAndEmptyAllowList() {
        assertThrows(IllegalArgumentException.class,
                () -> OrchestrationPolicy.builder().maxConcurrentDelegations(0).build());
        assertThrows(IllegalArgumentException.class,
                () -> OrchestrationPolicy.builder().maxConcurrentDelegations(CONCURRENT_TOO_HIGH).build());
        assertThrows(IllegalArgumentException.class,
                () -> OrchestrationPolicy.builder()
                        .maxConcurrentDelegations(CONCURRENT_FOUR)
                        .maxTotalDelegations(TOTAL_TOO_LOW)
                        .build());
        assertThrows(IllegalArgumentException.class,
                () -> OrchestrationPolicy.builder().maxDelegationTimeoutSeconds(TIMEOUT_TOO_LOW).build());
        assertThrows(IllegalArgumentException.class,
                () -> OrchestrationPolicy.builder().maxDelegationTimeoutSeconds(TIMEOUT_TOO_HIGH).build());
        assertThrows(IllegalArgumentException.class,
                () -> OrchestrationPolicy.builder()
                        .enabled(true)
                        .roleScopeMode(OrchestrationPolicy.RoleScopeMode.ALLOW_LIST)
                        .allowedAgentIds(Set.of())
                        .build());
    }
}
