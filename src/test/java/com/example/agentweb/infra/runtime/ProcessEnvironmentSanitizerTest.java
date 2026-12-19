package com.example.agentweb.infra.runtime;

import com.example.agentweb.domain.shared.AgentType;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 子 agent 进程环境隔离测试。
 *
 * @author alex
 * @since 2026-11-07
 */
class ProcessEnvironmentSanitizerTest {

    @Test
    void removesHostCredentialsAndUsesRunSpecificHome() {
        Map<String, String> environment = new HashMap<String, String>();
        environment.put("OPENAI_API_KEY", "host-value");
        environment.put("OPENAI_BASE_URL", "https://host.example");
        environment.put("GEMINI_API_KEY", "gemini-host-value");
        environment.put("GOOGLE_GEMINI_BASE_URL", "https://gemini.host.example");
        environment.put("ANTHROPIC_API_KEY", "host-value");
        environment.put("CLAUDE_CONFIG_DIR", "/host/claude");
        environment.put("PATH", "/bin");
        environment.put("HOME", "/host/home");
        environment.put("CODEX_HOME", "/host/codex");

        new ProcessEnvironmentSanitizer().sanitizeForSubAgent(
                environment, "/run/home", "/run/home/.codex");

        assertFalse(environment.containsKey("OPENAI_API_KEY"));
        assertFalse(environment.containsKey("OPENAI_BASE_URL"));
        assertFalse(environment.containsKey("GEMINI_API_KEY"));
        assertFalse(environment.containsKey("GOOGLE_GEMINI_BASE_URL"));
        assertFalse(environment.containsKey("ANTHROPIC_API_KEY"));
        assertFalse(environment.containsKey("CLAUDE_CONFIG_DIR"));
        assertEquals("/run/home", environment.get("HOME"));
        assertEquals("/run/home/.codex", environment.get("CODEX_HOME"));
        assertEquals("/bin", environment.get("PATH"));
    }

    @Test
    void sanitize_shouldPreserveGeminiCredentialsForMainAgent() {
        Map<String, String> environment = new HashMap<String, String>();
        environment.put("GEMINI_API_KEY", "g-key");
        environment.put("GOOGLE_GEMINI_BASE_URL", "https://gemini.example");
        environment.put("UNRELATED_SECRET", "drop-me");

        new ProcessEnvironmentSanitizer().sanitize(environment);

        assertEquals("g-key", environment.get("GEMINI_API_KEY"));
        assertEquals("https://gemini.example", environment.get("GOOGLE_GEMINI_BASE_URL"));
        assertFalse(environment.containsKey("UNRELATED_SECRET"));
    }

    @Test
    void sanitizeForLocalSubAgent_shouldPreserveHostCodexEnvAndStripOrchestrationAndUnrelatedSecrets() {
        Map<String, String> environment = new HashMap<String, String>();
        environment.put("HOME", "/host/home");
        environment.put("CODEX_HOME", "/host/codex");
        environment.put("OPENAI_API_KEY", "host-openai-key");
        environment.put("OPENAI_BASE_URL", "https://host.openai.example/v1");
        environment.put("PATH", "/usr/local/bin:/bin");
        environment.put("AGENT_WEB_ORCH_TOKEN", "orch-secret");
        environment.put("GEMINI_API_KEY", "gemini-host-value");
        environment.put("GOOGLE_GEMINI_BASE_URL", "https://gemini.host.example");
        environment.put("ANTHROPIC_API_KEY", "anthropic-host-value");
        environment.put("FEISHU_SECRET", "feishu-secret");

        new ProcessEnvironmentSanitizer().sanitizeForLocalSubAgent(environment);

        assertEquals("/host/home", environment.get("HOME"));
        assertEquals("/host/codex", environment.get("CODEX_HOME"));
        assertEquals("host-openai-key", environment.get("OPENAI_API_KEY"));
        assertEquals("https://host.openai.example/v1", environment.get("OPENAI_BASE_URL"));
        assertEquals("/usr/local/bin:/bin", environment.get("PATH"));
        assertFalse(environment.containsKey("AGENT_WEB_ORCH_TOKEN"));
        assertFalse(environment.containsKey("GEMINI_API_KEY"));
        assertFalse(environment.containsKey("GOOGLE_GEMINI_BASE_URL"));
        assertFalse(environment.containsKey("ANTHROPIC_API_KEY"));
        assertFalse(environment.containsKey("FEISHU_SECRET"));
    }

    @Test
    void sanitizeForLocalSubAgent_antigravityShouldPreserveGeminiEnvAndStripCodexAndOrchSecrets() {
        Map<String, String> environment = new HashMap<String, String>();
        environment.put("HOME", "/host/home");
        environment.put("GEMINI_API_KEY", "gemini-host-key");
        environment.put("GOOGLE_GEMINI_BASE_URL", "https://gemini.host.example");
        environment.put("XDG_CONFIG_HOME", "/host/config");
        environment.put("PATH", "/usr/local/bin:/bin");
        environment.put("OPENAI_API_KEY", "openai-host-key");
        environment.put("OPENAI_BASE_URL", "https://openai.host.example/v1");
        environment.put("CODEX_HOME", "/host/codex");
        environment.put("AGENT_WEB_ORCH_TOKEN", "orch-secret");
        environment.put("FEISHU_SECRET", "feishu-secret");

        new ProcessEnvironmentSanitizer().sanitizeForLocalSubAgent(environment, AgentType.ANTIGRAVITY);

        assertEquals("/host/home", environment.get("HOME"));
        assertEquals("gemini-host-key", environment.get("GEMINI_API_KEY"));
        assertEquals("https://gemini.host.example", environment.get("GOOGLE_GEMINI_BASE_URL"));
        assertEquals("/host/config", environment.get("XDG_CONFIG_HOME"));
        assertEquals("/usr/local/bin:/bin", environment.get("PATH"));
        assertFalse(environment.containsKey("OPENAI_API_KEY"));
        assertFalse(environment.containsKey("OPENAI_BASE_URL"));
        assertFalse(environment.containsKey("CODEX_HOME"));
        assertFalse(environment.containsKey("AGENT_WEB_ORCH_TOKEN"));
        assertFalse(environment.containsKey("FEISHU_SECRET"));
    }
}
