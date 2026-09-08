package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.shared.DomainText;
import lombok.Getter;

/**
 * 补收集扫描游标；(finished_at, run_id) 分页，绕回不永久排除晚提交行。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class WorkbenchDeliveryCollectionCursor {

    public static final String DEFAULT_NAME = "default";
    public static final String START_RUN_ID = "";

    private final String cursorName;
    private final long lastFinishedAt;
    private final String lastRunId;
    private final long updatedAtEpochMillis;

    private WorkbenchDeliveryCollectionCursor(
            String cursorName, long lastFinishedAt, String lastRunId,
            long updatedAtEpochMillis) {
        this.cursorName = DomainText.require(cursorName, "cursor name", 64);
        if (lastFinishedAt < 0L) {
            throw new IllegalArgumentException("lastFinishedAt must not be negative");
        }
        this.lastFinishedAt = lastFinishedAt;
        if (lastRunId == null) {
            throw new IllegalArgumentException("last run id must not be null");
        }
        if (lastRunId.length() > 128) {
            throw new IllegalArgumentException(
                    "last run id must contain at most 128 characters");
        }
        this.lastRunId = lastRunId;
        if (updatedAtEpochMillis < 0L) {
            throw new IllegalArgumentException("updatedAt must not be negative");
        }
        this.updatedAtEpochMillis = updatedAtEpochMillis;
    }

    public static WorkbenchDeliveryCollectionCursor initial(String cursorName) {
        return new WorkbenchDeliveryCollectionCursor(
                cursorName, 0L, START_RUN_ID, 0L);
    }

    public static WorkbenchDeliveryCollectionCursor of(
            String cursorName, long lastFinishedAt, String lastRunId,
            long updatedAtEpochMillis) {
        return new WorkbenchDeliveryCollectionCursor(
                cursorName, lastFinishedAt, lastRunId, updatedAtEpochMillis);
    }

    public WorkbenchDeliveryCollectionCursor advance(
            long finishedAt, String runId, long updatedAtEpochMillis) {
        return new WorkbenchDeliveryCollectionCursor(
                cursorName, finishedAt,
                DomainText.require(runId, "last run id", 128),
                updatedAtEpochMillis);
    }
}
