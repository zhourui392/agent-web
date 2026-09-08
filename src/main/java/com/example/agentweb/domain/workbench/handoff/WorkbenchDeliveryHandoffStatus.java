package com.example.agentweb.domain.workbench.handoff;

/**
 * 成果交接相对目标 Run 的生命周期状态。
 *
 * @author alex
 * @since 2026-09-08
 */
public enum WorkbenchDeliveryHandoffStatus {
    SUBMITTED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    INTERRUPTED
}
