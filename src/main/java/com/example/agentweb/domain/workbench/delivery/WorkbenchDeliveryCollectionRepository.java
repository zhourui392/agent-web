package com.example.agentweb.domain.workbench.delivery;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 交付收集回执写侧仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
public interface WorkbenchDeliveryCollectionRepository {

    void insert(WorkbenchDeliveryCollection collection);

    void update(WorkbenchDeliveryCollection collection);

    Optional<WorkbenchDeliveryCollection> findByRunId(String runId);

    List<String> findUncollectedSucceededRunIds(
            long afterFinishedAt, String afterRunId, int limit);

    List<WorkbenchDeliveryCollection> findDueRetries(Instant now, int limit);
}
