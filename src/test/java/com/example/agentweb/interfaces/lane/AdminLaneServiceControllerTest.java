package com.example.agentweb.interfaces.lane;

import com.example.agentweb.app.lane.LaneModels.LaneServiceImportResult;
import com.example.agentweb.app.lane.LaneModels.LaneServiceProfileView;
import com.example.agentweb.app.lane.LaneServiceRegistryAppService;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import com.example.agentweb.domain.auth.UserRole;
import com.example.agentweb.domain.lane.LaneConflictException;
import com.example.agentweb.domain.lane.LaneNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WebMvc slice tests for {@link AdminLaneServiceController} covering T5 and T20 authorization/errors.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@WebMvcTest(AdminLaneServiceController.class)
class AdminLaneServiceControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private LaneServiceRegistryAppService registryService;

    @MockBean
    private UserContext userContext;

    @Test
    void rejectsUnauthenticatedAndNonAdminUsers() throws Exception {
        when(userContext.currentUser()).thenReturn(Optional.empty());
        mockMvc.perform(get("/api/admin/lane-services"))
                .andExpect(status().isUnauthorized());

        when(userContext.currentUser()).thenReturn(Optional.of(
                new LoginUser("u1", "User", "u@test.local", UserRole.USER)));
        mockMvc.perform(get("/api/admin/lane-services"))
                .andExpect(status().isForbidden());
    }

    @Test
    void supportsListCreateImportAndConflictErrorsForAdmin() throws Exception {
        when(userContext.currentUser()).thenReturn(Optional.of(
                new LoginUser("admin", "Admin", "a@test.local", UserRole.ADMIN)));
        LaneServiceProfileView view = new LaneServiceProfileView(
                "svc-a", "Svc A", "java", "/ws/svc-a", "master", 9192, null,
                Map.of(), Map.of(), List.of("mvn test"), List.of(), List.of(), null, true, 100L, 100L);
        when(registryService.listServices()).thenReturn(List.of(view));
        when(registryService.create(any())).thenReturn(view);
        when(registryService.importServices(any()))
                .thenReturn(new LaneServiceImportResult(1, 0, List.of("warn"), List.of(view)));

        mockMvc.perform(get("/api/admin/lane-services"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.services[0].serviceId").value("svc-a"));

        mockMvc.perform(post("/api/admin/lane-services")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceId\":\"svc-a\",\"displayName\":\"Svc A\","
                                + "\"repoPath\":\"/ws/svc-a\",\"baseBranch\":\"master\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.portBase").value(9192));

        mockMvc.perform(post("/api/admin/lane-services/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"servicesJsonContent\":\"[]\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1));

        when(registryService.getService("missing")).thenThrow(new LaneNotFoundException("missing"));
        mockMvc.perform(get("/api/admin/lane-services/missing"))
                .andExpect(status().isNotFound());

        doThrow(new LaneConflictException("active lane")).when(registryService).delete("svc-a");
        mockMvc.perform(delete("/api/admin/lane-services/svc-a"))
                .andExpect(status().isConflict());
    }

    @Test
    void returns400ForBadRepositoryPath() throws Exception {
        when(userContext.currentUser()).thenReturn(Optional.of(
                new LoginUser("admin", "Admin", "a@test.local", UserRole.ADMIN)));
        when(registryService.create(any())).thenThrow(new IllegalArgumentException("Path out of allowed roots"));

        mockMvc.perform(post("/api/admin/lane-services")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceId\":\"svc-bad\",\"displayName\":\"Bad\","
                                + "\"repoPath\":\"/etc\",\"baseBranch\":\"master\"}"))
                .andExpect(status().isBadRequest());
    }
}
