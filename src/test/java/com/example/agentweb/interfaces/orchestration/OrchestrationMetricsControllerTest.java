package com.example.agentweb.interfaces.orchestration;

import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.Filter;
import com.example.agentweb.app.orchestration.OrchestrationMetricsQueryService.OrchestrationMetricsOverview;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import com.example.agentweb.domain.auth.UserRole;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Authorization, validation, and delegation tests for {@link OrchestrationMetricsController}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class OrchestrationMetricsControllerTest {

    @Test
    void rejectsUnauthenticatedAndNonAdminUsers() {
        OrchestrationMetricsQueryService service = mock(OrchestrationMetricsQueryService.class);
        UserContext userContext = mock(UserContext.class);
        OrchestrationMetricsController controller = new OrchestrationMetricsController(service, userContext);

        when(userContext.currentUser()).thenReturn(Optional.empty());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(
                ResponseStatusException.class,
                () -> controller.overview(30, null, null, null, null)).getStatusCode());

        when(userContext.currentUser()).thenReturn(Optional.of(
                new LoginUser("u1", "alice", "alice@local", UserRole.USER)));
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(
                ResponseStatusException.class,
                () -> controller.overview(30, null, null, null, null)).getStatusCode());
    }

    @Test
    void rejectsInvalidBoundsAndUnknownEnumValues() {
        OrchestrationMetricsQueryService service = mock(OrchestrationMetricsQueryService.class);
        UserContext userContext = adminContext();
        OrchestrationMetricsController controller = new OrchestrationMetricsController(service, userContext);

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(
                ResponseStatusException.class,
                () -> controller.overview(null, 2000L, 1000L, null, null)).getStatusCode());

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(
                ResponseStatusException.class,
                () -> controller.overview(null, null, null, "INVALID_MODE", null)).getStatusCode());

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(
                ResponseStatusException.class,
                () -> controller.overview(null, null, null, null, "UNKNOWN_RUNTIME")).getStatusCode());
    }

    @Test
    void normalizesFiltersClampsDaysAndDelegatesToQueryService() {
        OrchestrationMetricsQueryService service = mock(OrchestrationMetricsQueryService.class);
        OrchestrationMetricsOverview empty = new OrchestrationMetricsOverview(
                0L, 0L, 0L, 0L, 0L, 0L, 0L, 0.0,
                0L, 0L, 0L, 0L,
                0L, 0L, 0.0,
                0L, 0L,
                null, null, null,
                List.of(), List.of(), List.of(), Map.of(), Map.of(), List.of());
        when(service.overview(any())).thenReturn(empty);

        OrchestrationMetricsController controller = new OrchestrationMetricsController(service, adminContext());
        OrchestrationMetricsOverview result = controller.overview(
                999, null, null, "isolated_write", "codex");

        assertEquals(empty, result);
        ArgumentCaptor<Filter> captor = ArgumentCaptor.forClass(Filter.class);
        verify(service).overview(captor.capture());
        Filter captured = captor.getValue();
        assertNotNull(captured.createdAfter());
        assertEquals("ISOLATED_WRITE", captured.workspaceMode());
        assertEquals("CODEX", captured.agentType());
    }

    private UserContext adminContext() {
        UserContext ctx = mock(UserContext.class);
        when(ctx.currentUser()).thenReturn(Optional.of(
                new LoginUser("admin-1", "admin", "admin@local", UserRole.ADMIN)));
        return ctx;
    }
}
