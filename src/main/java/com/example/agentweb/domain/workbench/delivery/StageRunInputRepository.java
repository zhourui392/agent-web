package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.workbench.WorkbenchId;

import java.util.Optional;

/**
 * 阶段 Run 固定输入绑定写侧仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
public interface StageRunInputRepository {

    void insert(StageRunInput input);

    Optional<StageRunInput> findByRunId(String runId);

    Optional<StageRunInput> findByGeneration(
            WorkbenchId workbenchId,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration);
}
