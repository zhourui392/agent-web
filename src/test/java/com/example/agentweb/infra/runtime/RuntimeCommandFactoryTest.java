package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.SandboxMode;
import com.example.agentweb.app.runtime.port.SubAgentBinding;
import com.example.agentweb.app.runtime.port.WorkflowMcpBinding;
import com.example.agentweb.app.runtime.port.WorkspaceLayout;
import com.example.agentweb.domain.subagent.SubAgentHookDefinition;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import org.junit.jupiter.api.Test;
import com.example.agentweb.support.RealTempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Codex 命令 token、Sandbox 与多仓目录边界契约。
 *
 * @author alex
 * @since 2026-08-01
 */
class RuntimeCommandFactoryTest {

    @RealTempDir
    Path tempDir;

    @Test
    void createsReadOnlyCodexTokensForEverySelectedReadableRootOnlyInLayoutOrder()
            throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary"));
        Path readableSecond = Files.createDirectory(tempDir.resolve("readable-second"));
        Path readableFirst = Files.createDirectory(tempDir.resolve("readable-first"));
        Path undeclaredSibling = Files.createDirectory(
                tempDir.resolve("undeclared-sibling"));
        AgentExecutionPlan plan = RuntimePlanFixtures.readOnly("exec-read", primary,
                Arrays.asList(primary, readableSecond, readableFirst));
        RuntimeWorkspaceMaterializer materializer =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime"));
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                materializer.materialize(plan);

        List<String> tokens = new RuntimeCommandFactory("codex").create(plan, workspace);

        assertEquals("codex", tokens.get(0));
        assertOrdered(tokens, "--ask-for-approval", "never", "exec",
                "--ephemeral", "--json");
        assertOption(tokens, "-c", "allow_login_shell=false");
        assertFalse(tokens.contains("--ignore-rules"));
        assertFalse(tokens.contains("--ignore-user-config"));
        assertOption(tokens, "--sandbox", "read-only");
        assertOption(tokens, "--cd", primary.toRealPath().toString());
        assertEquals(Arrays.asList(
                        readableSecond.toRealPath().toString(),
                        readableFirst.toRealPath().toString()),
                optionValues(tokens, "--add-dir"));
        assertFalse(tokens.contains(undeclaredSibling.toRealPath().toString()));
        assertFalse(tokens.contains(tempDir.toRealPath().toString()));
        assertEquals("-", tokens.get(tokens.size() - 1));
    }

    @Test
    void createsWorkspaceWriteTokensForPrimaryAndEveryWritableExtraRepository()
            throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-write"));
        Path writableSecond = Files.createDirectory(tempDir.resolve("writable-second"));
        Path writableFirst = Files.createDirectory(tempDir.resolve("writable-first"));
        Path readableExtra = Files.createDirectory(tempDir.resolve("readable-extra"));
        AgentExecutionPlan plan = RuntimePlanFixtures.plan("exec-write", primary,
                Arrays.asList(primary, writableSecond, readableExtra, writableFirst),
                Arrays.asList(primary, writableSecond, writableFirst),
                SandboxMode.WORKSPACE_WRITE,
                Duration.ofSeconds(5L), 1024L);
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-write"))
                        .materialize(plan);

        List<String> tokens = new RuntimeCommandFactory("codex").create(plan, workspace);

        assertOption(tokens, "--sandbox", "workspace-write");
        assertOption(tokens, "--cd", primary.toRealPath().toString());
        assertEquals(Arrays.asList(
                        writableSecond.toRealPath().toString(),
                        writableFirst.toRealPath().toString()),
                optionValues(tokens, "--add-dir"));
        assertFalse(optionValues(tokens, "--add-dir").contains(
                readableExtra.toRealPath().toString()));
    }

    @Test
    void commandTokensAreImmutableAndRejectControlCharacters() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-safe"));
        AgentExecutionPlan plan = RuntimePlanFixtures.readOnly("exec-safe", primary,
                Collections.singletonList(primary));
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-safe"))
                        .materialize(plan);

        List<String> tokens = new RuntimeCommandFactory("codex").create(plan, workspace);

        assertThrows(UnsupportedOperationException.class, () -> tokens.add("unsafe"));
        assertThrows(IllegalArgumentException.class,
                () -> new RuntimeCommandFactory("codex\nmalicious"));
    }

    @Test
    void subAgentCommandUsesYoloExactContextInstructionsAndHookTrust() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-sub-agent"));
        AgentExecutionPlan base = RuntimePlanFixtures.readOnly(
                "exec-parent", primary, Collections.singletonList(primary));
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId("agent-1")
                .revision(1)
                .configurationHash("a".repeat(64))
                .credentialReference("sub-agent-secret:TEST")
                .contextWindowTokens(128000)
                .developerInstructions("Review changes and report risks.")
                .hooks(Arrays.asList(new SubAgentHookDefinition(
                        "guard", "PreToolUse", "Bash", 30, "exit 0")))
                .build();
        AgentExecutionPlan plan = new AgentExecutionPlan(
                base.getExecutionIdentity(), base.getRuntimeSelection(),
                base.getPromptPayload(), base.getWorkspaceLayout(),
                base.getCapabilityBinding(), base.getRuntimeLimits(), null, binding);
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-sub-agent"))
                        .materialize(plan);

        List<String> tokens = new RuntimeCommandFactory("codex").create(plan, workspace);

        assertOrdered(tokens, "--dangerously-bypass-approvals-and-sandbox",
                "exec", "--dangerously-bypass-hook-trust");
        assertFalse(tokens.contains("--sandbox"));
        assertOption(tokens, "-c", "skills.bundled.enabled=false");
        assertOption(tokens, "-c", "model_context_window=128000");
        assertOption(tokens, "-c",
                "developer_instructions=\"Review changes and report risks.\"");
        assertEquals("-", tokens.get(tokens.size() - 1));
    }

    @Test
    void subAgentCommandEscapesMultilineAndLongDeveloperInstructions() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-multiline-inst"));
        AgentExecutionPlan base = RuntimePlanFixtures.readOnly(
                "exec-multiline", primary, Collections.singletonList(primary));
        String body = "Rule 1: \"strict\"\n\tRule 2: keep\\path\r\n" + "x".repeat(5000);
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId("agent-long")
                .revision(1)
                .configurationHash("f".repeat(64))
                .developerInstructions(body)
                .build();
        AgentExecutionPlan plan = new AgentExecutionPlan(
                base.getExecutionIdentity(), base.getRuntimeSelection(),
                base.getPromptPayload(), base.getWorkspaceLayout(),
                base.getCapabilityBinding(), base.getRuntimeLimits(), null, binding);
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-multiline-inst"))
                        .materialize(plan);

        List<String> tokens = new RuntimeCommandFactory("codex").create(plan, workspace);

        String expected = "developer_instructions=\"Rule 1: \\\"strict\\\"\\n\\tRule 2: keep\\\\path\\r\\n"
                + "x".repeat(5000) + "\"";
        assertOption(tokens, "-c", expected);
    }

    @Test
    void subAgentCommandRejectsForbiddenControlCharsInDeveloperInstructions() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-ctrl-inst"));
        AgentExecutionPlan base = RuntimePlanFixtures.readOnly(
                "exec-ctrl", primary, Collections.singletonList(primary));
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId("agent-ctrl")
                .revision(1)
                .configurationHash("0".repeat(64))
                .developerInstructions("bad\u0007bell")
                .build();
        AgentExecutionPlan plan = new AgentExecutionPlan(
                base.getExecutionIdentity(), base.getRuntimeSelection(),
                base.getPromptPayload(), base.getWorkspaceLayout(),
                base.getCapabilityBinding(), base.getRuntimeLimits(), null, binding);
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-ctrl-inst"))
                        .materialize(plan);

        assertThrows(IllegalStateException.class,
                () -> new RuntimeCommandFactory("codex").create(plan, workspace));
    }

    @Test
    void gradedSubAgentsRespectSandboxModeWhenBypassDisabled() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-graded"));
        AgentExecutionPlan base = RuntimePlanFixtures.readOnly(
                "exec-graded", primary, Collections.singletonList(primary));
        SubAgentBinding roBinding = SubAgentBinding.builder()
                .agentId("agent-ro")
                .revision(1)
                .configurationHash("c".repeat(64))
                .credentialReference("sub-agent-secret:TEST")
                .workspaceAccess(SubAgentWorkspaceAccess.READ_ONLY)
                .build();
        AgentExecutionPlan roPlan = new AgentExecutionPlan(
                base.getExecutionIdentity(), base.getRuntimeSelection(),
                base.getPromptPayload(), base.getWorkspaceLayout(),
                base.getCapabilityBinding(), base.getRuntimeLimits(), null, roBinding);
        RuntimeWorkspaceMaterializer.MaterializedWorkspace roWorkspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-ro")).materialize(roPlan);

        List<String> roTokens = new RuntimeCommandFactory("codex", false).create(roPlan, roWorkspace);
        assertOrdered(roTokens, "--ask-for-approval", "never", "exec", "--sandbox", "read-only");
        assertFalse(roTokens.contains("--dangerously-bypass-approvals-and-sandbox"));

        SubAgentBinding rwBinding = SubAgentBinding.builder()
                .agentId("agent-rw")
                .revision(1)
                .configurationHash("d".repeat(64))
                .credentialReference("sub-agent-secret:TEST")
                .workspaceAccess(SubAgentWorkspaceAccess.ISOLATED_WRITE)
                .build();
        WorkspaceLayout writeLayout = new WorkspaceLayout(
                primary.toString(),
                Collections.singletonList(primary.toString()),
                Collections.singletonList(primary.toString()),
                com.example.agentweb.app.runtime.port.SandboxMode.WORKSPACE_WRITE);
        AgentExecutionPlan rwPlan = new AgentExecutionPlan(
                base.getExecutionIdentity(), base.getRuntimeSelection(),
                base.getPromptPayload(), writeLayout,
                base.getCapabilityBinding(), base.getRuntimeLimits(), null, rwBinding);
        RuntimeWorkspaceMaterializer.MaterializedWorkspace rwWorkspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-rw")).materialize(rwPlan);

        List<String> rwTokens = new RuntimeCommandFactory("codex", false).create(rwPlan, rwWorkspace);
        assertOrdered(rwTokens, "--ask-for-approval", "never", "exec", "--sandbox", "workspace-write",
                "--cd", primary.toRealPath().toString());
        assertFalse(rwTokens.contains("--dangerously-bypass-approvals-and-sandbox"));
    }

    @Test
    void subAgentCommandDisablesRepositorySkillsOutsidePublishedSelection() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-skills"));
        Path repositorySkill = Files.createDirectories(
                primary.resolve(".agents/skills/repository-only"));
        Path skillFile = repositorySkill.resolve("SKILL.md");
        Files.writeString(skillFile, "# Repository skill\n");
        AgentExecutionPlan base = RuntimePlanFixtures.readOnly(
                "exec-parent-skills", primary, Collections.singletonList(primary));
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId("agent-2")
                .revision(1)
                .configurationHash("b".repeat(64))
                .credentialReference("sub-agent-secret:TEST")
                .build();
        AgentExecutionPlan plan = new AgentExecutionPlan(
                base.getExecutionIdentity(), base.getRuntimeSelection(),
                base.getPromptPayload(), base.getWorkspaceLayout(),
                base.getCapabilityBinding(), base.getRuntimeLimits(), null, binding);
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-sub-agent-skills"))
                        .materialize(plan);

        List<String> tokens = new RuntimeCommandFactory("codex").create(plan, workspace);

        assertOption(tokens, "-c", "skills.config=[{path=\""
                + skillFile.toAbsolutePath().normalize() + "\",enabled=false}]");
    }

    @Test
    void subAgentCommandOmitsModelReasoningAndContextWindowWhenUnconfigured() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-local-defaults"));
        AgentExecutionPlan base = RuntimePlanFixtures.readOnly(
                "exec-local-defaults", primary, Collections.singletonList(primary));
        SubAgentBinding binding = SubAgentBinding.builder()
                .agentId("agent-local")
                .revision(1)
                .configurationHash("e".repeat(64))
                .build();
        AgentExecutionPlan plan = new AgentExecutionPlan(
                base.getExecutionIdentity(), base.getRuntimeSelection(),
                base.getPromptPayload(), base.getWorkspaceLayout(),
                base.getCapabilityBinding(), base.getRuntimeLimits(), null, binding);
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-local-defaults"))
                        .materialize(plan);

        List<String> tokens = new RuntimeCommandFactory("codex").create(plan, workspace);

        assertFalse(tokens.contains("--model"));
        assertFalse(tokens.contains("--dangerously-bypass-hook-trust"));
        assertTrue(optionValues(tokens, "-c").stream()
                .noneMatch(value -> value.startsWith("model_reasoning_effort=")));
        assertTrue(optionValues(tokens, "-c").stream()
                .noneMatch(value -> value.startsWith("model_context_window=")));
        assertTrue(optionValues(tokens, "-c").stream()
                .noneMatch(value -> value.startsWith("developer_instructions=")));
    }

    @Test
    void workflowMcpOverridesInjectedForChatButSuppressedForSubAgent() throws Exception {
        Path primary = Files.createDirectory(tempDir.resolve("primary-wf-mcp"));
        AgentExecutionPlan base = RuntimePlanFixtures.readOnly(
                "exec-wf-chat", primary, Collections.singletonList(primary));
        WorkflowMcpBinding wfBinding = new WorkflowMcpBinding(WorkflowMcpBinding.Spec.builder()
                .endpoint("http://127.0.0.1:18092/internal/mcp/workflow")
                .token("ephemeral-token-value")
                .build());
        AgentExecutionPlan chatPlan = base.withWorkflowMcpBinding(wfBinding);
        RuntimeWorkspaceMaterializer.MaterializedWorkspace workspace =
                new RuntimeWorkspaceMaterializer(tempDir.resolve("runtime-wf-mcp"))
                        .materialize(chatPlan);

        List<String> chatTokens = new RuntimeCommandFactory("codex").create(chatPlan, workspace);

        assertOption(chatTokens, "-c",
                "mcp_servers.agent_workflow.url=\"http://127.0.0.1:18092/internal/mcp/workflow\"");
        assertOption(chatTokens, "-c",
                "mcp_servers.agent_workflow.bearer_token_env_var=\"AGENT_WEB_WORKFLOW_TOKEN\"");
        assertOption(chatTokens, "-c", "mcp_servers.agent_workflow.required=false");
        assertOption(chatTokens, "-c", "mcp_servers.agent_workflow.default_tools_approval_mode=\"approve\"");
        assertFalse(chatTokens.toString().contains("ephemeral-token-value"));

        SubAgentBinding subBinding = SubAgentBinding.builder()
                .agentId("agent-sub").revision(1).configurationHash("f".repeat(64)).build();
        AgentExecutionPlan subPlan = new AgentExecutionPlan(
                base.getExecutionIdentity(), base.getRuntimeSelection(),
                base.getPromptPayload(), base.getWorkspaceLayout(),
                base.getCapabilityBinding(), base.getRuntimeLimits(), null,
                subBinding, wfBinding, Collections.emptySet(), Collections.emptySet());
        List<String> subTokens = new RuntimeCommandFactory("codex").create(subPlan, workspace);

        assertTrue(optionValues(subTokens, "-c").stream()
                .noneMatch(value -> value.startsWith("mcp_servers.agent_workflow.")));
    }

    private void assertOrdered(List<String> tokens, String... expected) {
        int cursor = -1;
        for (String token : expected) {
            int found = tokens.subList(cursor + 1, tokens.size()).indexOf(token);
            assertTrue(found >= 0, "missing command token: " + token);
            cursor += found + 1;
        }
    }

    private void assertOption(List<String> tokens, String option, String value) {
        assertTrue(optionValues(tokens, option).contains(value),
                "missing option " + option + "=" + value + " in " + tokens);
    }

    private List<String> optionValues(List<String> tokens, String option) {
        java.util.ArrayList<String> values = new java.util.ArrayList<String>();
        for (int index = 0; index + 1 < tokens.size(); index++) {
            if (option.equals(tokens.get(index))) {
                values.add(tokens.get(index + 1));
            }
        }
        return values;
    }
}
