package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.orchestration.WorkflowRecoveryRunner;
import com.example.agentweb.app.orchestration.WorkflowRecoveryRunner.RecoverySummary;
import com.example.agentweb.app.orchestration.WorkflowRecoveryRunner.WorkflowDispatchCallback;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link WorkflowStartupRecoveryListener}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class WorkflowStartupRecoveryListenerTest {

    @Test
    void skipsReconciliationWhenStateMachineDisabled() {
        WorkflowRecoveryRunner runner = mock(WorkflowRecoveryRunner.class);
        WorkflowStateMachineEngine engine = mock(WorkflowStateMachineEngine.class);
        WorkflowStartupRecoveryListener listener = new WorkflowStartupRecoveryListener(runner, engine, false);

        listener.onApplicationReady();

        verify(runner, never()).reconcile(any());
        verify(engine, never()).kick(any());
    }

    @Test
    void reconcilesAndForwardsRedispatchToEngineWhenEnabled() {
        WorkflowRecoveryRunner runner = mock(WorkflowRecoveryRunner.class);
        WorkflowStateMachineEngine engine = mock(WorkflowStateMachineEngine.class);
        when(runner.reconcile(any())).thenReturn(new RecoverySummary(1, 0, 0, 0));
        WorkflowStartupRecoveryListener listener = new WorkflowStartupRecoveryListener(runner, engine, true);

        listener.onApplicationReady();

        ArgumentCaptor<WorkflowDispatchCallback> captor = ArgumentCaptor.forClass(WorkflowDispatchCallback.class);
        verify(runner).reconcile(captor.capture());
        OrchestrationPlan plan = mock(OrchestrationPlan.class);
        when(plan.getId()).thenReturn("plan-123");
        captor.getValue().redispatch(plan);
        verify(engine).kick("plan-123");
    }

    @Test
    void swallowsRuntimeExceptionSoStartupIsNotBlocked() {
        WorkflowRecoveryRunner runner = mock(WorkflowRecoveryRunner.class);
        WorkflowStateMachineEngine engine = mock(WorkflowStateMachineEngine.class);
        when(runner.reconcile(any())).thenThrow(new IllegalStateException("db hiccup"));
        WorkflowStartupRecoveryListener listener = new WorkflowStartupRecoveryListener(runner, engine, true);

        listener.onApplicationReady();

        verify(runner).reconcile(any());
    }
}
