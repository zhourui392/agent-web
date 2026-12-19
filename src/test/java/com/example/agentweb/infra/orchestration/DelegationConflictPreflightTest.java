package com.example.agentweb.infra.orchestration;

import com.example.agentweb.infra.orchestration.DelegationConflictPreflight.PreflightResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link DelegationConflictPreflight#parseMergeTreeOutput(String, String)}.
 *
 * @author zhourui
 * @since 2026-12-19
 */
class DelegationConflictPreflightTest {

    @Test
    void parsesMultipleConflictFilesFromNameOnlyMergeTreeOutput() {
        String stdout = """
                0123456789abcdef0123456789abcdef01234567
                src/main/App.java
                docs/notes.md

                Auto-merging src/main/App.java
                CONFLICT (content): Merge conflict in src/main/App.java
                CONFLICT (content): Merge conflict in docs/notes.md
                """;

        PreflightResult result = DelegationConflictPreflight.parseMergeTreeOutput(stdout, "");

        assertFalse(result.clean());
        assertEquals(List.of("src/main/App.java", "docs/notes.md"), result.conflictFiles());
        assertTrue(result.summary().contains("CONFLICT (content)"));
    }

    @Test
    void fallsBackToConflictMessageRegexWhenHeaderSectionMissing() {
        String stdout = """
                Auto-merging shared.txt
                CONFLICT (content): Merge conflict in shared.txt
                """;

        PreflightResult result = DelegationConflictPreflight.parseMergeTreeOutput(stdout, "stderr info");

        assertFalse(result.clean());
        assertEquals(List.of("shared.txt"), result.conflictFiles());
        assertTrue(result.summary().contains("stderr info"));
    }
}
