package com.example.agentweb.app.orchestration.inbox;

import com.example.agentweb.domain.orchestration.OrchestrationPlan;

/**
 * Port invoked when a {@code STATE_MACHINE} plan enters {@code REPORTING} to generate
 * its one-page acceptance report and advance to {@code READY_FOR_REVIEW}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@FunctionalInterface
public interface WorkflowReportHandler {

    /**
     * Generates and persists the one-page final report for {@code planId}.
     *
     * @param planId orchestration plan ID
     * @return updated plan in {@code READY_FOR_REVIEW}
     */
    OrchestrationPlan generateReport(String planId);
}
