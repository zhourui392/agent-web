package com.example.agentweb.app.orchestration.inbox;

/**
 * Optional callback seam invoked after commit to wake the asynchronous workflow state machine.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@FunctionalInterface
public interface WorkflowEngineTrigger {

    /**
     * Schedules asynchronous evaluation of the given plan.
     *
     * @param planId orchestration plan ID
     */
    void kick(String planId);
}
