package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.workbench.WorkbenchId;

import java.util.Optional;

/**
 * 工作台发布目录写侧仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
public interface WorkbenchContextRepository {

    Optional<WorkbenchContext> findByWorkbenchId(WorkbenchId workbenchId);

    void insert(WorkbenchContext context);

    void update(WorkbenchContext context, long expectedVersion);
}
