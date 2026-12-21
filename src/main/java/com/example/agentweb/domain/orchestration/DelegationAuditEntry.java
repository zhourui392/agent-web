package com.example.agentweb.domain.orchestration;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Compact persisted audit entry capturing a tool or shell command executed by a
 * child role agent during its delegation run.
 *
 * @param toolName     tool name (e.g. {@code shell}, {@code run_command}, MCP tool)
 * @param commandClass classification ({@code TEST}, {@code BUILD}, or {@code OTHER})
 * @param summary      bounded redacted command or input summary
 * @param status       completion status ({@code SUCCEEDED} or {@code FAILED})
 * @param exitCode     optional process exit code
 * @param durationMs   optional execution duration in milliseconds
 * @author zhourui
 * @since 2026-12-20
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DelegationAuditEntry(
        String toolName,
        String commandClass,
        String summary,
        String status,
        Integer exitCode,
        Long durationMs) {

    /** Maximum length stored for a command or tool summary. */
    public static final int MAX_SUMMARY_CHARS = 300;

    /** Normalizes nullable fields and bounds summary length. */
    public DelegationAuditEntry {
        toolName = toolName == null || toolName.isBlank() ? "tool" : toolName.trim();
        commandClass = commandClass == null || commandClass.isBlank() ? "OTHER" : commandClass.trim();
        summary = bound(summary, MAX_SUMMARY_CHARS);
        status = status == null || status.isBlank() ? "SUCCEEDED" : status.trim();
    }

    /**
     * Returns whether this entry represents a test, build, or lint verification command.
     *
     * @return {@code true} for {@code TEST}, {@code BUILD}, or {@code LINT}
     */
    public boolean isVerificationCommand() {
        return "TEST".equals(commandClass)
                || "BUILD".equals(commandClass)
                || "LINT".equals(commandClass);
    }

    /**
     * Formats this entry as a compact single-line audit string for handoff prompts.
     *
     * @return formatted single-line summary
     */
    public String toCompactLine() {
        String exit = exitCode == null ? "" : " exit=" + exitCode;
        return "[" + commandClass + "/" + status + exit + "] "
                + (summary.isEmpty() ? toolName : summary);
    }

    private static String bound(String raw, int max) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String singleLine = raw.replace('\r', ' ').replace('\n', ' ').trim();
        return singleLine.length() <= max ? singleLine : singleLine.substring(0, max) + "...";
    }
}
