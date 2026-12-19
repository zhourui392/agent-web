package com.example.agentweb.infra.runtime;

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
}
