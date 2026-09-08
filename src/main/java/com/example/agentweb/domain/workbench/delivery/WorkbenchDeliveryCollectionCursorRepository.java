package com.example.agentweb.domain.workbench.delivery;

import java.util.Optional;

/**
 * 补收集扫描游标仓储。
 *
 * @author alex
 * @since 2026-09-08
 */
public interface WorkbenchDeliveryCollectionCursorRepository {

    Optional<WorkbenchDeliveryCollectionCursor> find(String cursorName);

    void upsert(WorkbenchDeliveryCollectionCursor cursor);
}
