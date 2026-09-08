package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.workbench.WorkbenchId;

import java.util.List;
import java.util.Optional;

/**
 * 托管成果候选写侧仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
public interface WorkbenchContextCandidateRepository {

    void insert(WorkbenchContextCandidate candidate);

    void update(WorkbenchContextCandidate candidate, long expectedVersion);

    Optional<WorkbenchContextCandidate> findById(String candidateId);

    Optional<WorkbenchContextCandidate> findBySourceRunContractHash(
            String sourceRunId, String contractId, String contentHash);

    List<WorkbenchContextCandidate> listByStage(
            WorkbenchId workbenchId, String stageInstanceIdentifier, int limit);

    Optional<Long> findMaxRevision(WorkbenchId workbenchId, String artifactId);
}
