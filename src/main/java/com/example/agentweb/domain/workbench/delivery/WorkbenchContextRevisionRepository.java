package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.workbench.WorkbenchId;

import java.util.Optional;

/**
 * 不可变托管成果版本写侧仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
public interface WorkbenchContextRevisionRepository {

    void insert(WorkbenchContextRevision revision);

    Optional<WorkbenchContextRevision> find(
            WorkbenchId workbenchId, String artifactId, long revision);
}
