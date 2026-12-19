package com.example.agentweb.interfaces.orchestration;

import com.example.agentweb.app.orchestration.DelegationQueryService;
import com.example.agentweb.app.orchestration.OrchestrationAppService;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.DelegationView;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.DelegationWorktreeActionView;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.SessionRunDelegationsView;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contract tests for {@link DelegationController}.
 *
 * @author zhourui
 * @since 2026-12-19
 */
class DelegationControllerTest {

    @Test
    void listStopIntegrateCleanupAndRejectInvalidAction() throws Exception {
        OrchestrationAppService appService = mock(OrchestrationAppService.class);
        DelegationQueryService queryService = mock(DelegationQueryService.class);
        DelegationView view = sampleView();
        when(appService.listDelegationsForUser("run-1")).thenReturn(List.of(view));
        when(appService.stopDelegationForUser("run-1", "del-1")).thenReturn(view);
        when(appService.integrateDelegationForUser("run-1", "del-1", "SQUASH_COMMIT"))
                .thenReturn(new DelegationWorktreeActionView(
                        "del-1", "INTEGRATED", "ACTIVE", List.of(), "ok"));
        when(appService.cleanupDelegationWorktreeForUser("run-1", "del-1"))
                .thenReturn(new DelegationWorktreeActionView(
                        "del-1", "INTEGRATED", "CLEANED", List.of(), "cleaned"));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new DelegationController(appService, queryService)).build();

        mvc.perform(get("/api/chat/runs/run-1/delegations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].delegationId").value("del-1"))
                .andExpect(jsonPath("$[0].workspaceMode").value("ISOLATED_WRITE"));
        mvc.perform(post("/api/chat/runs/run-1/delegations/del-1/stop"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("CANCEL_REQUESTED"));
        mvc.perform(post("/api/chat/runs/run-1/delegations/del-1/worktree/integrate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"strategy\":\"SQUASH_COMMIT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.integrationStatus").value("INTEGRATED"));
        mvc.perform(post("/api/chat/runs/run-1/delegations/del-1/worktree/cleanup"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cleanupStatus").value("CLEANED"));
        mvc.perform(post("/api/chat/runs/run-1/delegations/del-1/worktree/unknown"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listsSessionDelegationsGroupedByRun() throws Exception {
        OrchestrationAppService appService = mock(OrchestrationAppService.class);
        DelegationQueryService queryService = mock(DelegationQueryService.class);
        when(queryService.listBySession("sess-1")).thenReturn(List.of(
                new SessionRunDelegationsView("run-1", 10L, 11L, List.of(sampleView()))));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new DelegationController(appService, queryService)).build();

        mvc.perform(get("/api/chat/session/sess-1/delegations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].runId").value("run-1"))
                .andExpect(jsonPath("$[0].userMessageId").value(10))
                .andExpect(jsonPath("$[0].assistantMessageId").value(11))
                .andExpect(jsonPath("$[0].delegations[0].delegationId").value("del-1"));
    }

    private DelegationView sampleView() {
        return DelegationView.builder()
                .delegationId("del-1")
                .agentId("agent-1")
                .mentionName("coder")
                .displayName("Coder")
                .revision(1)
                .sequenceNo(1)
                .workspaceMode("ISOLATED_WRITE")
                .status("CANCEL_REQUESTED")
                .integrationStatus("UNMERGED")
                .cleanupStatus("ACTIVE")
                .build();
    }
}
