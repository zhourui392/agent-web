package com.example.agentweb.interfaces.subagent.admin;

import com.example.agentweb.app.subagent.SubAgentAdminAppService;
import com.example.agentweb.app.subagent.SubAgentDraftInput;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import com.example.agentweb.domain.auth.UserRole;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentInUseException;
import com.example.agentweb.domain.subagent.SubAgentUnavailableException;
import com.example.agentweb.domain.subagent.SubAgentVersionConflictException;
import com.example.agentweb.interfaces.subagent.SubAgentExceptionHandler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理员子 agent 接口本地 Codex 默认配置契约测试。
 *
 * @author alex
 * @since 2026-12-20
 */
class AdminSubAgentControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-20T00:00:00Z");

    @Test
    void createAcceptsMinimalBodyAndOmitsEndpointAndApiKeyFromResponse() throws Exception {
        SubAgentAdminAppService appService = mock(SubAgentAdminAppService.class);
        UserContext userContext = mock(UserContext.class);
        when(userContext.currentUser()).thenReturn(Optional.of(adminUser()));
        SubAgentDefinition created = createdDefinition("agent-1", "reviewer", "代码审查");
        when(appService.create(any(SubAgentDraftInput.class), eq("admin-1"))).thenReturn(created);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new AdminSubAgentController(appService, userContext)).build();

        mvc.perform(post("/api/admin/sub-agents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mentionName\":\"reviewer\",\"displayName\":\"代码审查\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("agent-1"))
                .andExpect(jsonPath("$.agentType").value("CODEX"))
                .andExpect(jsonPath("$.model").value(""))
                .andExpect(jsonPath("$.reasoningEffort").value(""))
                .andExpect(jsonPath("$.contextWindowTokens").doesNotExist())
                .andExpect(jsonPath("$.endpoint").doesNotExist())
                .andExpect(jsonPath("$.hasApiKey").doesNotExist());

        ArgumentCaptor<SubAgentDraftInput> captor = ArgumentCaptor.forClass(SubAgentDraftInput.class);
        verify(appService).create(captor.capture(), eq("admin-1"));
        assertEquals("reviewer", captor.getValue().getMentionName());
        assertEquals("代码审查", captor.getValue().getDisplayName());
    }

    @Test
    void createIgnoresLegacyEndpointAndApiKeyFields() throws Exception {
        SubAgentAdminAppService appService = mock(SubAgentAdminAppService.class);
        UserContext userContext = mock(UserContext.class);
        when(userContext.currentUser()).thenReturn(Optional.of(adminUser()));
        when(appService.create(any(SubAgentDraftInput.class), eq("admin-1")))
                .thenReturn(createdDefinition("agent-2", "legacy-client", "旧客户端"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new AdminSubAgentController(appService, userContext)).build();

        mvc.perform(post("/api/admin/sub-agents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mentionName\":\"legacy-client\",\"displayName\":\"旧客户端\","
                                + "\"endpoint\":\"https://legacy.example/v1\",\"apiKey\":\"sk-legacy\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.endpoint").doesNotExist())
                .andExpect(jsonPath("$.hasApiKey").doesNotExist());

        ArgumentCaptor<SubAgentDraftInput> captor = ArgumentCaptor.forClass(SubAgentDraftInput.class);
        verify(appService).create(captor.capture(), eq("admin-1"));
        assertEquals("legacy-client", captor.getValue().getMentionName());
    }

    @Test
    void createAcceptsAntigravityAgentType() throws Exception {
        SubAgentAdminAppService appService = mock(SubAgentAdminAppService.class);
        UserContext userContext = mock(UserContext.class);
        when(userContext.currentUser()).thenReturn(Optional.of(adminUser()));
        SubAgentDraftConfig agyConfig = SubAgentDraftConfig.builder()
                .agentType(AgentType.ANTIGRAVITY)
                .mentionName("agy-helper")
                .displayName("AGY 助手")
                .build();
        when(appService.create(any(SubAgentDraftInput.class), eq("admin-1")))
                .thenReturn(SubAgentDefinition.create("agent-agy", agyConfig, NOW));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new AdminSubAgentController(appService, userContext)).build();

        mvc.perform(post("/api/admin/sub-agents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mentionName\":\"agy-helper\",\"displayName\":\"AGY 助手\","
                                + "\"agentType\":\"ANTIGRAVITY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.agentType").value("ANTIGRAVITY"));

        ArgumentCaptor<SubAgentDraftInput> captor = ArgumentCaptor.forClass(SubAgentDraftInput.class);
        verify(appService).create(captor.capture(), eq("admin-1"));
        assertEquals(AgentType.ANTIGRAVITY, captor.getValue().getAgentType());
    }

    @Test
    void validateReportsLocalCliRuntime() throws Exception {
        SubAgentAdminAppService appService = mock(SubAgentAdminAppService.class);
        UserContext userContext = mock(UserContext.class);
        when(userContext.currentUser()).thenReturn(Optional.of(adminUser()));
        when(appService.validate("agent-1"))
                .thenReturn(createdDefinition("agent-1", "reviewer", "代码审查"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new AdminSubAgentController(appService, userContext)).build();

        mvc.perform(post("/api/admin/sub-agents/agent-1/validate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.localConfiguration").value("PASSED"))
                .andExpect(jsonPath("$.archivedCapabilities").value("PASSED"))
                .andExpect(jsonPath("$.agentType").value("CODEX"))
                .andExpect(jsonPath("$.runtime").value("LOCAL_CLI"))
                .andExpect(jsonPath("$.gatewayConnection").doesNotExist());
    }

    @Test
    void createRejectsNonAdminUser() {
        SubAgentAdminAppService appService = mock(SubAgentAdminAppService.class);
        UserContext userContext = mock(UserContext.class);
        LoginUser regularUser = new LoginUser("user-1", "alice", "alice@example.com", UserRole.USER);
        when(userContext.currentUser()).thenReturn(Optional.of(regularUser));
        AdminSubAgentController controller = new AdminSubAgentController(appService, userContext);

        assertThrows(IllegalStateException.class, () -> controller.create(new SubAgentAdminRequest()));
    }

    @Test
    void deleteReturnsNoContentAndMapsDomainConflicts() throws Exception {
        SubAgentAdminAppService appService = mock(SubAgentAdminAppService.class);
        UserContext userContext = mock(UserContext.class);
        when(userContext.currentUser()).thenReturn(Optional.of(adminUser()));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new AdminSubAgentController(appService, userContext))
                .setControllerAdvice(new SubAgentExceptionHandler())
                .build();

        mvc.perform(delete("/api/admin/sub-agents/agent-1").header("If-Match", "3"))
                .andExpect(status().isNoContent());
        verify(appService).delete("agent-1", 3L, "admin-1");

        doThrow(new SubAgentUnavailableException("missing"))
                .when(appService).delete("missing", 0L, "admin-1");
        mvc.perform(delete("/api/admin/sub-agents/missing").header("If-Match", "0"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SUB_AGENT_UNAVAILABLE"));

        doThrow(new SubAgentVersionConflictException("stale"))
                .when(appService).delete("stale", 1L, "admin-1");
        mvc.perform(delete("/api/admin/sub-agents/stale").header("If-Match", "1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUB_AGENT_VERSION_CONFLICT"));

        doThrow(SubAgentInUseException.referencedByModes("used", List.of("走查模式")))
                .when(appService).delete("used", 2L, "admin-1");
        mvc.perform(delete("/api/admin/sub-agents/used").header("If-Match", "2"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUB_AGENT_IN_USE"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("走查模式")));
    }

    @Test
    void deleteRejectsNonAdminUser() {
        SubAgentAdminAppService appService = mock(SubAgentAdminAppService.class);
        UserContext userContext = mock(UserContext.class);
        LoginUser regularUser = new LoginUser("user-1", "alice", "alice@example.com", UserRole.USER);
        when(userContext.currentUser()).thenReturn(Optional.of(regularUser));
        AdminSubAgentController controller = new AdminSubAgentController(appService, userContext);

        assertThrows(IllegalStateException.class, () -> controller.delete("agent-1", 1L));
    }

    private LoginUser adminUser() {
        return new LoginUser("admin-1", "admin", "admin@example.com", UserRole.ADMIN);
    }

    private SubAgentDefinition createdDefinition(String id, String mentionName, String displayName) {
        SubAgentDraftConfig config = SubAgentDraftConfig.builder()
                .mentionName(mentionName)
                .displayName(displayName)
                .build();
        return SubAgentDefinition.create(id, config, NOW);
    }
}
