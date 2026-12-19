package com.example.agentweb.domain.subagent;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 子 agent 草稿、发布版本和授权不变量。
 *
 * @author alex
 * @since 2026-11-07
 */
class SubAgentDefinitionTest {

    private static final Instant NOW = Instant.parse("2026-11-07T00:00:00Z");

    @Test
    void publishesImmutableRevisionAndSeparatesGrantedAvailability() {
        SubAgentDefinition definition = SubAgentDefinition.create(
                "agent-1", config("reviewer", "secret-a"), NOW);

        definition.publish(definition.getVersion(), config("reviewer", "secret-a"),
                "admin-1", NOW.plusSeconds(1));
        int published = definition.getPublishedRevision().getRevision();
        SubAgentRevision original = definition.requireRevision(published);

        definition.saveDraft(definition.getVersion(), config("reviewer-v2", "secret-b"),
                NOW.plusSeconds(2));
        definition.replaceGrants(definition.getVersion(), Set.of("user-2"),
                NOW.plusSeconds(3));

        assertEquals("reviewer", original.getConfiguration().getMentionName());
        assertEquals(published, definition.getPublishedRevision().getRevision());
        assertTrue(definition.isAvailableTo("user-2"));
        assertFalse(definition.isAvailableTo("user-1"));
        assertThrows(SubAgentUnavailableException.class,
                () -> definition.requireAvailableTo("user-1"));
    }

    @Test
    void disablingStopsNewAvailabilityWithoutChangingPublishedRevision() {
        SubAgentDefinition definition = SubAgentDefinition.create(
                "agent-2", config("reviewer", "secret-a"), NOW);
        definition.publish(definition.getVersion(), config("reviewer", "secret-a"),
                "admin-1", NOW.plusSeconds(1));
        definition.replaceGrants(definition.getVersion(), Set.of("user-1"),
                NOW.plusSeconds(2));
        int published = definition.getPublishedRevision().getRevision();

        definition.disable(definition.getVersion(), NOW.plusSeconds(3));

        assertFalse(definition.isAvailableTo("user-1"));
        assertEquals(published, definition.getPublishedRevision().getRevision());
        definition.enable(definition.getVersion(), NOW.plusSeconds(4));
        assertTrue(definition.isAvailableTo("user-1"));
    }

    @Test
    void configurationHashExcludesCredentialReference() {
        SubAgentDraftConfig first = config("reviewer", "secret-a");
        SubAgentDraftConfig second = config("reviewer", "secret-b");

        assertEquals(first.configurationHash(), second.configurationHash());
        assertNotEquals(first.getCredentialReference(), second.getCredentialReference());
    }

    @Test
    void rejectsEndpointWithoutAConcreteHttpHost() {
        assertThrows(IllegalArgumentException.class,
                () -> new SubAgentDraftConfig(
                        "reviewer", "Reviewer", "", "https:///v1",
                        "sub-agent-secret:TEST", "gpt-5", "high", null,
                        List.of(), List.of(), List.of(), ""));
    }

    private SubAgentDraftConfig config(String mentionName, String credential) {
        return new SubAgentDraftConfig(
                mentionName, "Code reviewer", "Reviews changes",
                "https://gateway.example/v1", credential, "gpt-5", "high", 128000,
                List.of(new SubAgentCapabilitySelection("review", "1.0.0", true)),
                List.of(new SubAgentCapabilitySelection("repo", "1.0.0", true)),
                List.of(new SubAgentHookDefinition(
                        "guard", "PreToolUse", "Bash", 30, "exit 0")),
                "Review correctness and report risks.");
    }
}
