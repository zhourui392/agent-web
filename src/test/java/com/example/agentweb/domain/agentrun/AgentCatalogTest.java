package com.example.agentweb.domain.agentrun;

import com.example.agentweb.domain.shared.AgentType;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Agent 暴露策略、默认资格与运行时可用性领域测试。
 *
 * @author alex
 * @since 2026-07-29
 */
class AgentCatalogTest {

    @Test
    void retiredClaudeShouldBeHiddenAndRejectedEvenWithStaleRegistration() {
        AgentCatalog catalog = catalogWithNative();

        assertFalse(catalog.offers().stream().anyMatch(offer -> offer.getType() == AgentType.CLAUDE));
        assertThrows(AgentPolicyViolationException.class,
                () -> catalog.requireChatAvailable(AgentType.CLAUDE, "test"));
        assertThrows(AgentPolicyViolationException.class,
                () -> catalog.resolveChatSelection("CLAUDE", AgentType.CODEX, "test"));
    }

    @Test
    void nativeAvailableOnBoundEnvironment_shouldBeSelectableDiagnosisButNotDefault() {
        AgentCatalog catalog = catalogWithNative();

        AgentOffer offer = catalog.offer(AgentType.NATIVE);

        assertEquals("诊断 Agent", offer.getDisplayName());
        assertEquals(AgentPurpose.DIAGNOSIS, offer.getPurpose());
        assertTrue(offer.isUserSelectable());
        assertTrue(offer.isAvailable());
        assertTrue(offer.supportsEnvironment("test"));
        assertFalse(offer.isDefaultEligible());
        assertEquals(AgentType.NATIVE,
                catalog.resolveChatSelection(" native ", AgentType.CODEX, "test"));
    }

    @Test
    void nativeRuntimeMissing_shouldRetainDescriptionButRejectNewChat() {
        AgentCatalog catalog = new AgentCatalog(Arrays.asList(
                AgentRuntimeAvailability.availableEverywhere(AgentType.CODEX),
                AgentRuntimeAvailability.availableEverywhere(AgentType.CLAUDE)));

        AgentOffer offer = catalog.offer(AgentType.NATIVE);
        AgentRuntimeUnavailableException error = assertThrows(
                AgentRuntimeUnavailableException.class,
                () -> catalog.resolveChatSelection("NATIVE", AgentType.CODEX, "test"));

        assertFalse(offer.isAvailable());
        assertEquals("AGENT_RUNTIME_UNAVAILABLE", error.getCode());
    }

    @Test
    void nativeEnvironmentMismatch_shouldRejectWithStableCode() {
        AgentCatalog catalog = catalogWithNative();

        AgentRuntimeUnavailableException error = assertThrows(
                AgentRuntimeUnavailableException.class,
                () -> catalog.resolveChatSelection("NATIVE", AgentType.CODEX, "prod"));

        assertEquals("AGENT_ENV_UNAVAILABLE", error.getCode());
    }

    @Test
    void blankSelection_shouldUseOnlyDefaultEligibleAgent() {
        AgentCatalog catalog = catalogWithNative();

        assertEquals(AgentType.CODEX,
                catalog.resolveChatSelection("  ", AgentType.CODEX, "test"));
        AgentPolicyViolationException error = assertThrows(
                AgentPolicyViolationException.class,
                () -> catalog.resolveChatSelection(null, AgentType.NATIVE, "test"));
        assertEquals("AGENT_NOT_DEFAULT_ELIGIBLE", error.getCode());
    }

    @Test
    void defaultEligibleTypes_shouldExcludeNative() {
        AgentCatalog catalog = catalogWithNative();

        assertEquals(Arrays.asList(AgentType.CODEX, AgentType.ANTIGRAVITY),
                catalog.defaultEligibleTypes());
    }

    @Test
    void antigravityAvailable_shouldBeSelectableGeneralAndDefaultEligible() {
        AgentCatalog catalog = catalogWithNative();

        AgentOffer offer = catalog.offer(AgentType.ANTIGRAVITY);

        assertEquals("Antigravity", offer.getDisplayName());
        assertEquals(AgentPurpose.GENERAL, offer.getPurpose());
        assertTrue(offer.isUserSelectable());
        assertTrue(offer.isAvailable());
        assertTrue(offer.isDefaultEligible());
        assertEquals(AgentType.ANTIGRAVITY,
                catalog.resolveChatSelection("antigravity", AgentType.CODEX, "test"));
    }

    @Test
    void unknownSelection_shouldReturnStablePolicyCode() {
        AgentCatalog catalog = catalogWithNative();

        AgentPolicyViolationException error = assertThrows(
                AgentPolicyViolationException.class,
                () -> catalog.resolveChatSelection("gemini", AgentType.CODEX, "test"));

        assertEquals("UNKNOWN_AGENT_TYPE", error.getCode());
    }

    private AgentCatalog catalogWithNative() {
        return new AgentCatalog(Arrays.asList(
                AgentRuntimeAvailability.availableEverywhere(AgentType.CODEX),
                AgentRuntimeAvailability.availableEverywhere(AgentType.ANTIGRAVITY),
                AgentRuntimeAvailability.availableEverywhere(AgentType.CLAUDE),
                AgentRuntimeAvailability.availableOn(
                        AgentType.NATIVE, Collections.singleton("test"))));
    }
}
