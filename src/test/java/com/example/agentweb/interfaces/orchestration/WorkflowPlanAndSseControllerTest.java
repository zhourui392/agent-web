package com.example.agentweb.interfaces.orchestration;

import com.example.agentweb.app.orchestration.inbox.WorkflowConflictException;
import com.example.agentweb.app.orchestration.inbox.WorkflowEventHub;
import com.example.agentweb.app.orchestration.inbox.WorkflowFeatureDisabledException;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowBucketCounts;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowCreateResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowPlanListResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.WorkflowTransitionResponse;
import com.example.agentweb.app.orchestration.inbox.WorkflowInboxQueryService;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService.CancelOutcome;
import com.example.agentweb.app.orchestration.inbox.WorkflowPlanAppService.CreateOutcome;
import com.example.agentweb.app.orchestration.workflow.WorkflowEventPublisher;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import com.example.agentweb.domain.auth.UserRole;
import com.example.agentweb.domain.orchestration.OrchestrationPlanEventRepository;
import com.example.agentweb.domain.orchestration.WorkflowPlanEvent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WebMvc tests for {@link WorkflowPlanController} and {@link WorkflowSseController}
 * plus {@link WorkflowEventHub} tests covering T20 and T21 SSE replay/filtering.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@WebMvcTest({WorkflowPlanController.class, WorkflowSseController.class})
class WorkflowPlanAndSseControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-20T05:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private WorkflowPlanAppService planAppService;

    @MockBean
    private WorkflowInboxQueryService queryService;

    @MockBean
    private WorkflowEventHub eventHub;

    @MockBean
    private UserContext userContext;

    @Test
    void enforcesCreateStatusCodesConflictAndNotFound() throws Exception {
        when(userContext.currentUser()).thenReturn(Optional.of(
                new LoginUser("u1", "User 1", "u1@test.local", UserRole.USER)));

        WorkflowCreateResponse created = new WorkflowCreateResponse(
                "p1", "Demo", "CREATED", "TIERED", "STATE_MACHINE", NOW.toEpochMilli());
        when(planAppService.createPlan(eq("u1"), any()))
                .thenReturn(new CreateOutcome(created, true))
                .thenReturn(new CreateOutcome(created, false))
                .thenThrow(new WorkflowFeatureDisabledException("off"));

        String body = "{\"title\":\"Demo\",\"requirementText\":\"Req\"}";
        mockMvc.perform(post("/api/orchestration/plans").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("p1"));
        mockMvc.perform(post("/api/orchestration/plans").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/orchestration/plans").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isServiceUnavailable());

        when(queryService.listPlans("u1", false, "ALL", 50, "mine"))
                .thenReturn(new WorkflowPlanListResponse(new WorkflowBucketCounts(1, 2, 0, 0), List.of()));
        mockMvc.perform(get("/api/orchestration/plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.actionRequired").value(1));

        when(queryService.getPlanDetail("missing", "u1", false)).thenReturn(Optional.empty());
        mockMvc.perform(get("/api/orchestration/plans/missing"))
                .andExpect(status().isNotFound());

        when(planAppService.decideDesign(eq("p1"), eq("approve"), eq("u1"), eq(false), any()))
                .thenThrow(new WorkflowConflictException("stale version"));
        mockMvc.perform(post("/api/orchestration/plans/p1/design/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0}"))
                .andExpect(status().isConflict());

        when(planAppService.cancelPlan(eq("p1"), eq("u1"), eq(false), any()))
                .thenReturn(new CancelOutcome(new WorkflowTransitionResponse("p1", "CANCELLED", 2L), true));
        mockMvc.perform(post("/api/orchestration/plans/p1/cancel"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.workflowState").value("CANCELLED"));
    }

    @Test
    void sseRejectsNonOwnerAndHubReplaysAndFiltersByOwner() throws Exception {
        when(userContext.currentUser()).thenReturn(Optional.of(
                new LoginUser("u1", "User 1", "u1@test.local", UserRole.USER)));
        when(queryService.canAccessPlan("p-other", "u1", false)).thenReturn(false);
        mockMvc.perform(get("/api/orchestration/plans/p-other/stream")
                        .header("Last-Event-ID", "2"))
                .andExpect(status().isNotFound());

        OrchestrationPlanEventRepository eventRepo = mock(OrchestrationPlanEventRepository.class);
        WorkflowInboxQueryService hubQuery = mock(WorkflowInboxQueryService.class);
        when(hubQuery.findPlanOwner("p-u1")).thenReturn(Optional.of("u1"));
        when(hubQuery.findPlanOwner("p-u2")).thenReturn(Optional.of("u2"));
        WorkflowPlanEvent e3 = new WorkflowPlanEvent(
                "p-u1", 3L, "workflow_state_changed", "{\"workflowState\":\"RESEARCHING\"}", NOW);
        when(eventRepo.findAfterSeq("p-u1", 2L, 500)).thenReturn(List.of(e3));

        WorkflowEventPublisher publisher = new WorkflowEventPublisher(eventRepo, Clock.fixed(NOW, ZoneOffset.UTC));
        WorkflowEventHub hub = new WorkflowEventHub(eventRepo, hubQuery, publisher);
        assertEquals(List.of(e3), hub.replayPlanEvents("p-u1", 2L));

        List<WorkflowPlanEvent> u1Events = new ArrayList<>();
        hub.subscribeUserInbox("u1", u1Events::add);
        hub.onEvent(e3);
        hub.onEvent(new WorkflowPlanEvent("p-u2", 1L, "workflow_state_changed", "{}", NOW));
        assertEquals(1, u1Events.size());
        assertEquals("p-u1", u1Events.get(0).planId());
        assertTrue(hub.formatSseData(e3).contains("\"seq\":3"));
    }
}
