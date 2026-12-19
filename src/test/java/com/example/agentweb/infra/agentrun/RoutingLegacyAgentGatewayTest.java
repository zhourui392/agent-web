package com.example.agentweb.infra.agentrun;

import com.example.agentweb.app.agentrun.port.AgentStreamResult;
import com.example.agentweb.app.agentrun.port.HistoryDeliveryMode;
import com.example.agentweb.config.EnvProperties;
import com.example.agentweb.config.cli.AgentCliProperties;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.infra.cli.AntigravityCliDialect;
import com.example.agentweb.infra.git.GitProcessEnvCustomizer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RoutingLegacyAgentGateway} 路由委托与 Antigravity 子进程执行测试。
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Tag("process-integration")
class RoutingLegacyAgentGatewayTest {

    @TempDir
    Path tempDir;

    private final List<RoutingLegacyAgentGateway> gateways = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (RoutingLegacyAgentGateway gateway : gateways) {
            gateway.close();
        }
    }

    @Test
    void codexRequests_shouldDelegateDirectlyToCodexRuntime() {
        CliAgentRuntime codex = mock(CliAgentRuntime.class);
        when(codex.extractResumeId(AgentType.CODEX, "line")).thenReturn("tid-1");
        when(codex.historyDeliveryMode(AgentType.CODEX)).thenReturn(HistoryDeliveryMode.PROMPT_PREFIX);
        RoutingLegacyAgentGateway gateway = newGateway(codex, new AgentCliProperties());

        assertEquals("tid-1", gateway.extractResumeId(AgentType.CODEX, "line"));
        assertEquals(HistoryDeliveryMode.PROMPT_PREFIX, gateway.historyDeliveryMode(AgentType.CODEX));
        gateway.stopStream("sess-1");

        verify(codex).extractResumeId(AgentType.CODEX, "line");
        verify(codex).stopStream("sess-1");
    }

    @Test
    void antigravityStreamJson_shouldWriteStdinEmitLinesAndDetectTurnEnd() throws Exception {
        Path capturedStdin = tempDir.resolve("stdin.txt");
        Path script = writeScript("agy-legacy.sh", "#!/bin/sh\n"
                + "cat > " + capturedStdin + "\n"
                + "printf '%s\\n' '{\"event\":\"init\",\"conversation_id\":\"agy-leg-1\"}'\n"
                + "printf '%s\\n' '{\"event\":\"step_update\",\"step_update\":{\"step_index\":1,"
                + "\"step_type\":\"agent_response\",\"text_delta\":\"legacy-ok\"}}'\n"
                + "printf '%s\\n' '{\"event\":\"result\",\"result\":{\"conversation_id\":\"agy-leg-1\","
                + "\"status\":\"SUCCESS\",\"response\":\"legacy-ok\"}}'\n"
                + "sleep 5\n");

        AgentCliProperties props = new AgentCliProperties();
        props.getAntigravity().setExec(script.toString());
        props.getAntigravity().setStdin(true);
        RoutingLegacyAgentGateway gateway = newGateway(mock(CliAgentRuntime.class), props);

        List<String> lines = new ArrayList<>();
        AtomicReference<AgentStreamResult> resultRef = new AtomicReference<>();
        gateway.runStreamWithResult(AgentType.ANTIGRAVITY, tempDir.toString(), "ping",
                "s1", null, null, 10L, lines::add, resultRef::set, null, Collections.emptyMap());

        assertEquals(0, resultRef.get().getExitCode());
        assertTrue(resultRef.get().isCompletedNormally());
        assertTrue(Files.readString(capturedStdin, StandardCharsets.UTF_8).contains("\"event\":\"user\""));
        assertEquals("agy-leg-1", gateway.extractResumeId(AgentType.ANTIGRAVITY, lines.get(0)));
        assertTrue(gateway.normalizeChunk(AgentType.ANTIGRAVITY, lines.get(1)).get(0).contains("legacy-ok"));
    }

    @Test
    void antigravityWithStdinDisabled_shouldCloseStdinAndReadFixture() throws Exception {
        Path fixture = Files.writeString(tempDir.resolve("events.ndjson"),
                "{\"event\":\"init\",\"conversation_id\":\"agy-fix-1\"}\n"
                        + "{\"event\":\"result\",\"result\":{\"status\":\"SUCCESS\",\"response\":\"from-file\"}}\n",
                StandardCharsets.UTF_8);

        AgentCliProperties props = new AgentCliProperties();
        props.getAntigravity().setExec("/bin/cat");
        props.getAntigravity().setArgs(List.of(fixture.toString()));
        props.getAntigravity().setStdin(false);
        RoutingLegacyAgentGateway gateway = newGateway(mock(CliAgentRuntime.class), props);

        List<String> lines = new ArrayList<>();
        AtomicReference<AgentStreamResult> resultRef = new AtomicReference<>();
        gateway.runStreamWithResult(AgentType.ANTIGRAVITY, tempDir.toString(), "ignored",
                "s2", null, null, 10L, lines::add, resultRef::set, null, Collections.emptyMap());

        assertEquals(0, resultRef.get().getExitCode());
        assertEquals(2, lines.size());
        assertEquals("agy-fix-1", gateway.extractResumeId(AgentType.ANTIGRAVITY, lines.get(0)));
    }

    private RoutingLegacyAgentGateway newGateway(CliAgentRuntime delegate, AgentCliProperties props) {
        GitProcessEnvCustomizer git = mock(GitProcessEnvCustomizer.class);
        RoutingLegacyAgentGateway gateway = new RoutingLegacyAgentGateway(
                delegate, props, new EnvProperties(), git, new AntigravityCliDialect());
        gateways.add(gateway);
        return gateway;
    }

    private Path writeScript(String name, String content) throws Exception {
        Path path = tempDir.resolve(name);
        Files.writeString(path, content, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
        return path;
    }
}
