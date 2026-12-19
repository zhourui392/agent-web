package com.example.agentweb.app.orchestration.port;

import com.example.agentweb.domain.orchestration.DelegationIntegrationStatus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Aggregate result of integrating a delegation worktree across all of its repositories.
 *
 * @param integrationStatus resulting aggregate integration status
 * @param repoResults       per-repository merge audit results
 * @param conflictFiles     aggregated conflicting file paths (prefixed with repo path for multi-repo)
 * @param message           human-readable summary
 * @author zhourui
 * @since 2026-12-19
 */
public record IntegrationOutcome(
        DelegationIntegrationStatus integrationStatus,
        List<RepoIntegrationResult> repoResults,
        List<String> conflictFiles,
        String message) {

    /**
     * Validates non-null status and defensively copies list fields.
     *
     * @param integrationStatus resulting integration status
     * @param repoResults       per-repository results
     * @param conflictFiles     conflicting file paths
     * @param message           human-readable summary
     */
    public IntegrationOutcome {
        Objects.requireNonNull(integrationStatus, "integrationStatus must not be null");
        repoResults = repoResults == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(repoResults));
        conflictFiles = conflictFiles == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(conflictFiles));
        message = message == null ? "" : message;
    }
}
