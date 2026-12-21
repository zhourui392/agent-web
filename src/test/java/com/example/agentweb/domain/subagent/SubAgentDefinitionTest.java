package com.example.agentweb.domain.subagent;

import com.example.agentweb.domain.shared.AgentType;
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
 * @author zhourui
 * @since 2026-11-07
 */
class SubAgentDefinitionTest {

    private static final Instant NOW = Instant.parse("2026-11-07T00:00:00Z");
    private static final int CONTEXT_WINDOW = 128000;
    private static final int HOOK_TIMEOUT = 30;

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
    void workspaceAccessDefaultsToInheritYoloAndAffectsHashOnlyWhenGraded() {
        SubAgentDraftConfig legacy = config("reviewer", "secret-a");
        SubAgentDraftConfig explicitLegacy = legacy.withWorkspaceAccess(SubAgentWorkspaceAccess.INHERIT_YOLO);
        SubAgentDraftConfig readOnly = legacy.withWorkspaceAccess(SubAgentWorkspaceAccess.READ_ONLY);
        SubAgentDraftConfig isolatedWrite = legacy.withWorkspaceAccess(SubAgentWorkspaceAccess.ISOLATED_WRITE);

        assertEquals(SubAgentWorkspaceAccess.INHERIT_YOLO, legacy.getWorkspaceAccess());
        assertEquals(legacy.configurationHash(), explicitLegacy.configurationHash());
        assertNotEquals(legacy.configurationHash(), readOnly.configurationHash());
        assertNotEquals(readOnly.configurationHash(), isolatedWrite.configurationHash());
        assertEquals(SubAgentWorkspaceAccess.READ_ONLY, readOnly.withCredentialReference("secret-c").getWorkspaceAccess());
        assertEquals(SubAgentWorkspaceAccess.INHERIT_YOLO, SubAgentWorkspaceAccess.fromStringOrDefault(null));
        assertEquals(SubAgentWorkspaceAccess.INHERIT_YOLO, SubAgentWorkspaceAccess.fromStringOrDefault("  "));
        assertEquals(SubAgentWorkspaceAccess.READ_ONLY, SubAgentWorkspaceAccess.fromStringOrDefault("read_only"));
        assertThrows(IllegalArgumentException.class,
                () -> SubAgentWorkspaceAccess.fromStringOrDefault("FULL_ROOT"));
    }

    @Test
    void rejectsEndpointWithoutAConcreteHttpHost() {
        assertThrows(IllegalArgumentException.class,
                () -> SubAgentDraftConfig.builder()
                        .mentionName("reviewer")
                        .displayName("Reviewer")
                        .endpoint("https:///v1")
                        .credentialReference("sub-agent-secret:TEST")
                        .model("gpt-5")
                        .reasoningEffort("high")
                        .build());
    }

    @Test
    void allowsLocalCodexDefaultsWithoutEndpointCredentialModelOrReasoning() {
        SubAgentDraftConfig defaultConfig = SubAgentDraftConfig.builder()
                .mentionName("local-reviewer")
                .displayName("Local reviewer")
                .endpoint("   ")
                .credentialReference(" ")
                .model("")
                .reasoningEffort("   ")
                .build();

        assertFalse(defaultConfig.hasCredentialReference());
        assertEquals("", defaultConfig.getEndpoint());
        assertEquals("", defaultConfig.getModel());
        assertEquals("", defaultConfig.getReasoningEffort());
        org.junit.jupiter.api.Assertions.assertNull(defaultConfig.getContextWindowTokens());

        SubAgentDefinition definition = SubAgentDefinition.create("agent-local", defaultConfig, NOW);
        definition.publish(definition.getVersion(), defaultConfig, "admin-1", NOW.plusSeconds(1));
        SubAgentRevision published = definition.requireRevision(1);
        assertEquals(defaultConfig.configurationHash(), published.getConfigurationHash());
    }

    @Test
    void rejectsInvalidReasoningEffortWhenExplicitlyProvided() {
        assertThrows(IllegalArgumentException.class,
                () -> SubAgentDraftConfig.builder()
                        .mentionName("reviewer")
                        .displayName("Reviewer")
                        .reasoningEffort("123 bad!")
                        .build());
        SubAgentDraftConfig blank = SubAgentDraftConfig.builder()
                .mentionName("reviewer")
                .displayName("Reviewer")
                .reasoningEffort("")
                .build();
        assertEquals("", blank.getReasoningEffort());
    }

    @Test
    void supportsAntigravityAgentTypeWithDistinctHashAndRejectsUnsupportedOptions() {
        SubAgentDraftConfig codex = SubAgentDraftConfig.builder()
                .mentionName("helper")
                .displayName("Helper")
                .build();
        SubAgentDraftConfig agy = SubAgentDraftConfig.builder()
                .agentType(AgentType.ANTIGRAVITY)
                .mentionName("helper")
                .displayName("Helper")
                .build();

        assertEquals(AgentType.CODEX, codex.getAgentType());
        assertEquals(AgentType.ANTIGRAVITY, agy.getAgentType());
        assertNotEquals(codex.configurationHash(), agy.configurationHash());

        SubAgentDefinition definition = SubAgentDefinition.create("agent-agy", agy, NOW);
        definition.publish(definition.getVersion(), agy, "admin-1", NOW.plusSeconds(1));
        assertEquals(AgentType.ANTIGRAVITY, definition.requireRevision(1).getConfiguration().getAgentType());

        assertThrows(IllegalArgumentException.class, () -> SubAgentDraftConfig.builder()
                .agentType(AgentType.NATIVE).mentionName("native").displayName("Native").build());
        assertThrows(IllegalArgumentException.class, () -> SubAgentDraftConfig.builder()
                .agentType(AgentType.ANTIGRAVITY).mentionName("agy-hook").displayName("AGY Hook")
                .hooks(List.of(new SubAgentHookDefinition("g", "PreToolUse", "Bash", HOOK_TIMEOUT, "exit 0")))
                .build());
        assertThrows(IllegalArgumentException.class, () -> SubAgentDraftConfig.builder()
                .agentType(AgentType.ANTIGRAVITY).mentionName("agy-ctx").displayName("AGY Ctx")
                .contextWindowTokens(CONTEXT_WINDOW).build());
    }

    @Test
    void requireDeletableAllowsUnusedDraftAndPublishedDefinitions() {
        SubAgentDefinition draft = SubAgentDefinition.create("agent-draft", config("draft", "s"), NOW);
        draft.requireDeletable(0L, 0, List.of());

        SubAgentDefinition published = SubAgentDefinition.create("agent-pub", config("pub", "s"), NOW);
        published.publish(0L, config("pub", "s"), "admin-1", NOW.plusSeconds(1));
        published.requireDeletable(published.getVersion(), 0, List.of());
    }

    @Test
    void requireDeletableRejectsStaleVersionActiveExecutionsAndModeReferences() {
        SubAgentDefinition definition = SubAgentDefinition.create("agent-del", config("del", "s"), NOW);
        definition.publish(0L, config("del", "s"), "admin-1", NOW.plusSeconds(1));
        long currentVersion = definition.getVersion();

        assertThrows(SubAgentVersionConflictException.class,
                () -> definition.requireDeletable(currentVersion - 1, 0, List.of()));

        SubAgentInUseException activeFailure = assertThrows(SubAgentInUseException.class,
                () -> definition.requireDeletable(currentVersion, 2, List.of()));
        assertTrue(activeFailure.getMessage().contains("2"));

        SubAgentInUseException modeFailure = assertThrows(SubAgentInUseException.class,
                () -> definition.requireDeletable(currentVersion, 0, List.of("模式A", "模式B")));
        assertTrue(modeFailure.getMessage().contains("模式A"));
        assertTrue(modeFailure.getMessage().contains("模式B"));
    }

    private SubAgentDraftConfig config(String mentionName, String credential) {
        return SubAgentDraftConfig.builder()
                .mentionName(mentionName)
                .displayName("Code reviewer")
                .description("Reviews changes")
                .endpoint("https://gateway.example/v1")
                .credentialReference(credential)
                .model("gpt-5")
                .reasoningEffort("high")
                .contextWindowTokens(CONTEXT_WINDOW)
                .skills(List.of(new SubAgentCapabilitySelection("review", "1.0.0", true)))
                .mcpServers(List.of(new SubAgentCapabilitySelection("repo", "1.0.0", true)))
                .hooks(List.of(new SubAgentHookDefinition(
                        "guard", "PreToolUse", "Bash", HOOK_TIMEOUT, "exit 0")))
                .globalPrompt("Review correctness and report risks.")
                .build();
    }
}
