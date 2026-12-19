package com.example.agentweb.domain.subagent;

import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.shared.DomainText;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.Locale;
import java.util.Set;

/**
 * 管理员发布的 Codex command hook。脚本随发布版本冻结。
 *
 * @author alex
 * @since 2026-11-07
 */
@Getter
@EqualsAndHashCode
public final class SubAgentHookDefinition {

    private static final Set<String> EVENTS = Set.of(
            "SessionStart", "SessionEnd", "UserPromptSubmit", "PreToolUse",
            "PostToolUse", "Stop", "Interrupt");
    private static final int MAX_SCRIPT_LENGTH = 128 * 1024;

    private final String identifier;
    private final String event;
    private final String matcher;
    private final int timeoutSeconds;
    private final String script;
    private final String packageHash;

    public SubAgentHookDefinition(String identifier, String event, String matcher,
                                  int timeoutSeconds, String script) {
        this.identifier = DomainText.require(identifier, "sub-agent hook identifier", 120);
        String normalizedEvent = DomainText.require(event, "sub-agent hook event", 80);
        if (!EVENTS.contains(normalizedEvent)) {
            throw new IllegalArgumentException("unsupported sub-agent hook event");
        }
        this.event = normalizedEvent;
        this.matcher = normalizeMatcher(matcher);
        if (timeoutSeconds < 1 || timeoutSeconds > 600) {
            throw new IllegalArgumentException("sub-agent hook timeout must be between 1 and 600 seconds");
        }
        this.timeoutSeconds = timeoutSeconds;
        this.script = DomainText.require(script, "sub-agent hook script", MAX_SCRIPT_LENGTH);
        this.packageHash = hash(this);
    }

    private static String normalizeMatcher(String value) {
        if (value == null || value.trim().isEmpty()) {
            return ".*";
        }
        return DomainText.require(value, "sub-agent hook matcher", 256);
    }

    private static String hash(SubAgentHookDefinition hook) {
        StringBuilder canonical = new StringBuilder();
        CanonicalHashing.appendFramed(canonical, "schema", "sub-agent-hook@1");
        CanonicalHashing.appendFramed(canonical, "identifier", hook.identifier);
        CanonicalHashing.appendFramed(canonical, "event", hook.event);
        CanonicalHashing.appendFramed(canonical, "matcher",
                hook.matcher.toLowerCase(Locale.ROOT));
        CanonicalHashing.appendFramed(canonical, "timeoutSeconds", hook.timeoutSeconds);
        CanonicalHashing.appendFramed(canonical, "script", hook.script);
        return CanonicalHashing.sha256(canonical.toString());
    }
}
