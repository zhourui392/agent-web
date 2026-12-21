package com.example.agentweb.domain.orchestration;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable metadata reference to a validated stage artifact persisted on disk.
 *
 * @param stagePhase   stage that produced this artifact (e.g. {@code DESIGNING})
 * @param artifactType logical artifact type (e.g. {@code DESIGN_DOC}, {@code REPORT})
 * @param relativePath path relative to the plan artifact directory
 * @param sha256       lowercase hex SHA-256 digest of the artifact file
 * @param summary      concise human-readable summary
 * @param createdAt    timestamp when the artifact was recorded
 * @author zhourui
 * @since 2026-12-20
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record StageArtifact(
        String stagePhase,
        String artifactType,
        String relativePath,
        String sha256,
        String summary,
        Instant createdAt) {

    /** Validates required metadata fields on construction. */
    public StageArtifact {
        stagePhase = requireNonBlank(stagePhase, "stagePhase");
        artifactType = requireNonBlank(artifactType, "artifactType");
        relativePath = requireNonBlank(relativePath, "relativePath");
        sha256 = requireNonBlank(sha256, "sha256");
        summary = summary == null ? "" : summary.trim();
        createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }
}
