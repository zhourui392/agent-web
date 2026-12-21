package com.example.agentweb.interfaces.lane;

import com.example.agentweb.app.lane.LaneModels.LaneWorkspaceView;
import com.example.agentweb.app.lane.LaneProvisioningPort;
import com.example.agentweb.app.lane.LaneQueryService;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import com.example.agentweb.domain.auth.UserRole;
import com.example.agentweb.domain.lane.LaneForbiddenException;
import com.example.agentweb.domain.lane.LaneNotFoundException;
import com.example.agentweb.domain.lane.LaneStatus;
import com.example.agentweb.domain.lane.LaneWorkspace;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WebMvc slice tests for {@link LaneController} covering T20 owner/ADMIN lane isolation.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@WebMvcTest(LaneController.class)
class LaneControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-20T04:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private LaneQueryService queryService;

    @MockBean
    private LaneProvisioningPort provisioningPort;

    @MockBean
    private UserContext userContext;

    @Test
    void enforcesAuthAndOwnerIsolationOnListAndRelease() throws Exception {
        when(userContext.currentUser()).thenReturn(Optional.empty());
        mockMvc.perform(get("/api/orchestration/lanes"))
                .andExpect(status().isUnauthorized());

        when(userContext.currentUser()).thenReturn(Optional.of(
                new LoginUser("u1", "User 1", "u1@test.local", UserRole.USER)));
        LaneWorkspaceView view = new LaneWorkspaceView(
                "lane-1", "plan-1", "u1", "slug-1", 1, "vv-slug-1", "ACTIVE",
                Map.of("svc-a", 9202), List.of(), null, NOW.toEpochMilli(), NOW.toEpochMilli(), null);
        when(queryService.listActiveLanes("u1", false)).thenReturn(List.of(view));

        mockMvc.perform(get("/api/orchestration/lanes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].laneId").value("lane-1"))
                .andExpect(jsonPath("$[0].slot").value(1))
                .andExpect(jsonPath("$[0].vibeTag").value("vv-slug-1"));

        when(provisioningPort.releaseLane("lane-other", "u1", false, false))
                .thenThrow(new LaneNotFoundException("not found"));
        mockMvc.perform(post("/api/orchestration/lanes/lane-other/release"))
                .andExpect(status().isNotFound());

        when(provisioningPort.releaseLane("lane-1", "u1", false, true))
                .thenThrow(new LaneForbiddenException("admin only"));
        mockMvc.perform(post("/api/orchestration/lanes/lane-1/release")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"force\":true}"))
                .andExpect(status().isForbidden());

        LaneWorkspace released = LaneWorkspace.builder()
                .laneId("lane-1").planId("plan-1").ownerUserId("u1").laneSlug("slug-1")
                .slot(1).vibeTag("vv-slug-1").status(LaneStatus.RELEASED)
                .createdAt(NOW).updatedAt(NOW).releasedAt(NOW).build();
        when(provisioningPort.releaseLane("lane-1", "u1", false, false)).thenReturn(released);
        mockMvc.perform(post("/api/orchestration/lanes/lane-1/release"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RELEASED"));
    }
}
