package com.example.agentweb.domain.workbench;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * RuntimeSelection 规范指纹与 Hash 合同测试。
 *
 * @author alex
 * @since 2026-09-08
 */
class RuntimeSelectionCanonicalTest {

    @Test
    void fingerprintShouldIgnoreVersionPolicyAndTreatNullAsEmpty() {
        String left = RuntimeSelectionCanonical.fingerprint(
                null, "CODEX", null, null, null, null);
        String right = RuntimeSelectionCanonical.fingerprint(
                "", "CODEX", "", "", "", "");
        assertEquals(left, right);
    }

    @Test
    void hashShouldIncludeSchemaAndExactVersionPolicy() {
        String configured = RuntimeSelectionCanonical.hash(
                "p1", "CODEX", "https://api", "model-a", "high", "cloud",
                "CONFIGURED", "");
        String exact = RuntimeSelectionCanonical.hash(
                "p1", "CODEX", "https://api", "model-a", "high", "cloud",
                "EXACT", "0.42.0");
        assertNotEquals(configured, exact);
        assertEquals(exact, RuntimeSelectionCanonical.hash(
                "p1", "CODEX", "https://api", "model-a", "high", "cloud",
                "EXACT", "0.42.0"));
    }
}
