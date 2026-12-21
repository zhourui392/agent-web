package com.example.agentweb.app.orchestration.chatmcp;

import com.example.agentweb.app.lane.LaneModels.LaneServiceProfileView;
import com.example.agentweb.app.lane.LaneServiceRegistryAppService;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.ClarificationAnswer;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowBucketCounts;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCancelRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowClarifyRequest;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanDetail;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanListResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowTransitionResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxQueryService;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService.CancelOutcome;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanDeps;
import com.example.agentweb.domain.worktree.WorkspacePathPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link WorkflowChatMcpToolService} 6 个对话并行任务工具的单元测试。
 *
 * @author zhourui
 * @since 2026-12-21
 */
class WorkflowChatMcpToolServiceTest {

    private static final Instant EXPIRES = Instant.parse("2026-12-21T10:00:00Z");

    private WorkflowPlanAppService planAppService;
    private WorkflowInboxQueryService queryService;
    private WorkflowPlanDeps deps;
    private WorkspacePathPolicy pathPolicy;
    private LaneServiceRegistryAppService laneRegistry;
    private WorkflowChatMcpToolService service;
    private WorkflowMcpLease lease;

    @BeforeEach
    void setUp() {
        planAppService = mock(WorkflowPlanAppService.class);
        queryService = mock(WorkflowInboxQueryService.class);
        deps = mock(WorkflowPlanDeps.class);
        pathPolicy = mock(WorkspacePathPolicy.class);
        laneRegistry = mock(LaneServiceRegistryAppService.class);
        when(deps.stateMachineEnabled()).thenReturn(true);
        when(deps.pathPolicy()).thenReturn(pathPolicy);
        when(pathPolicy.requireExistingDirectory("/repo/app")).thenReturn("/repo/app");
        when(pathPolicy.defaultWorkspaceRoot()).thenReturn(Optional.of("/repo/default"));
        service = new WorkflowChatMcpToolService(planAppService, queryService, deps, laneRegistry);
        lease = new WorkflowMcpLease("run-1", "sess-1", "user-1", false, "/repo/app", EXPIRES);
    }

    @Test
    void proposeWorkflowPlanValidatesDraftWithoutCreatingPlan() {
        ProposeWorkflowDraftCommand cmd = new ProposeWorkflowDraftCommand(
                "支持异步导出", "实现异步导出接口与重试队列", null,
                List.of("svc-a", "svc-a", "svc-b"), "auto", true, "跨服务改造");

        WorkflowMcpToolResult result = service.proposeWorkflowPlan(lease, cmd);

        assertFalse(result.error());
        assertEquals(false, result.payload().get("created"));
        assertEquals("workflow-plan-draft", result.payload().get("fenceLanguage"));
        @SuppressWarnings("unchecked")
        Map<String, Object> draft = (Map<String, Object>) result.payload().get("draft");
        assertTrue(String.valueOf(draft.get("clientRequestId")).startsWith("chat-draft-"));
        assertEquals("/repo/app", draft.get("workspaceRoot"));
        assertEquals(List.of("svc-a", "svc-b"), draft.get("targetServices"));
        assertEquals("AUTO", draft.get("hitlPolicy"));
        assertEquals(true, draft.get("forceDesign"));
        assertEquals("跨服务改造", draft.get("rationale"));
        verify(planAppService, never()).createPlan(any(), any());
    }

    @Test
    void proposeWorkflowPlanRejectsDisabledFeatureAndBadArguments() {
        when(deps.stateMachineEnabled()).thenReturn(false);
        WorkflowMcpToolResult disabled = service.proposeWorkflowPlan(
                lease, new ProposeWorkflowDraftCommand("T", "R", null, List.of(), null, false, null));
        assertTrue(disabled.error());
        assertEquals("FEATURE_DISABLED", disabled.payload().get("errorCode"));

        when(deps.stateMachineEnabled()).thenReturn(true);
        WorkflowMcpToolResult blankTitle = service.proposeWorkflowPlan(
                lease, new ProposeWorkflowDraftCommand("  ", "R", null, List.of(), null, false, null));
        assertTrue(blankTitle.error());
        assertEquals("INVALID_ARGUMENTS", blankTitle.payload().get("errorCode"));

        when(pathPolicy.requireExistingDirectory("/bad"))
                .thenThrow(new IllegalArgumentException("directory not allowed"));
        WorkflowMcpToolResult badPath = service.proposeWorkflowPlan(
                lease, new ProposeWorkflowDraftCommand("T", "R", "/bad", List.of(), null, false, null));
        assertTrue(badPath.error());
        assertEquals("INVALID_ARGUMENTS", badPath.payload().get("errorCode"));
    }

    @Test
    void listLaneServicesFiltersOnlyEnabledProfiles() {
        LaneServiceProfileView enabled = new LaneServiceProfileView(
                "svc-1", "订单服务", "java", "/repo/order", "main", 8080, null,
                Map.of(), Map.of(), List.of(), List.of(), List.of(), null, true, 1L, 1L);
        LaneServiceProfileView disabled = new LaneServiceProfileView(
                "svc-2", "废弃服务", "java", "/repo/old", "main", 8081, null,
                Map.of(), Map.of(), List.of(), List.of(), List.of(), null, false, 1L, 1L);
        when(laneRegistry.listServices()).thenReturn(List.of(enabled, disabled));

        WorkflowMcpToolResult result = service.listLaneServices(lease);

        assertFalse(result.error());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> services = (List<Map<String, Object>>) result.payload().get("services");
        assertEquals(1, services.size());
        assertEquals("svc-1", services.get(0).get("serviceId"));
        assertEquals("/repo/app", result.payload().get("sessionWorkingDir"));
        assertEquals("/repo/default", result.payload().get("defaultWorkspaceRoot"));
    }

    @Test
    void listAndGetWorkflowPlansRespectLeaseScope() {
        when(queryService.listPlans("user-1", false, "ALL", 50, "mine"))
                .thenReturn(new WorkflowPlanListResponse(new WorkflowBucketCounts(1, 0, 0, 0), List.of()));
        WorkflowMcpToolResult listResult = service.listWorkflowPlans(lease, null, 200);
        assertFalse(listResult.error());
        verify(queryService).listPlans("user-1", false, "ALL", 50, "mine");

        when(queryService.getPlanDetail("missing", "user-1", false)).thenReturn(Optional.empty());
        WorkflowMcpToolResult missing = service.getWorkflowPlan(lease, "missing");
        assertTrue(missing.error());
        assertEquals("NOT_FOUND", missing.payload().get("errorCode"));

        WorkflowPlanDetail detail = mock(WorkflowPlanDetail.class);
        when(queryService.getPlanDetail("plan-1", "user-1", false)).thenReturn(Optional.of(detail));
        WorkflowMcpToolResult found = service.getWorkflowPlan(lease, "plan-1");
        assertFalse(found.error());
        assertEquals(detail, found.payload().get("plan"));
    }

    @Test
    void submitClarificationAndCancelDelegateToPlanAppService() {
        when(planAppService.submitClarification(eq("plan-1"), eq("user-1"), eq(false),
                any(WorkflowClarifyRequest.class)))
                .thenReturn(new WorkflowTransitionResponse("plan-1", "CLARIFYING", 2L));
        List<ClarificationAnswer> answers = List.of(new ClarificationAnswer("q1", "方案A", null));

        WorkflowMcpToolResult clarified = service.submitClarification(lease, "plan-1", 1L, answers);
        assertFalse(clarified.error());

        when(planAppService.cancelPlan(eq("plan-1"), eq("user-1"), eq(false),
                any(WorkflowCancelRequest.class)))
                .thenReturn(new CancelOutcome(new WorkflowTransitionResponse("plan-1", "CANCELLED", 3L), true));
        WorkflowMcpToolResult cancelled = service.cancelWorkflowPlan(lease, "plan-1", 2L, null, "不再需要");

        assertFalse(cancelled.error());
        assertEquals(true, cancelled.payload().get("accepted"));
        ArgumentCaptor<WorkflowCancelRequest> captor = ArgumentCaptor.forClass(WorkflowCancelRequest.class);
        verify(planAppService).cancelPlan(eq("plan-1"), eq("user-1"), eq(false), captor.capture());
        assertFalse(Boolean.TRUE.equals(captor.getValue().releaseLane()));
        assertEquals("不再需要", captor.getValue().reason());
    }
}
