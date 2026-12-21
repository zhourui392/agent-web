package com.example.agentweb.interfaces.lane;

import com.example.agentweb.app.lane.LaneModels.LaneServiceImportCommand;
import com.example.agentweb.app.lane.LaneModels.LaneServiceImportResult;
import com.example.agentweb.app.lane.LaneModels.LaneServiceProfileView;
import com.example.agentweb.app.lane.LaneModels.LaneServiceUpsertCommand;
import com.example.agentweb.app.lane.LaneServiceRegistryAppService;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import com.example.agentweb.domain.lane.LaneConflictException;
import com.example.agentweb.domain.lane.LaneNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * ADMIN REST controller for managing Lane service profiles and importing {@code services.json}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@RestController
@RequestMapping(path = "/api/admin/lane-services", produces = MediaType.APPLICATION_JSON_VALUE)
public class AdminLaneServiceController {

    private final LaneServiceRegistryAppService registryService;
    private final UserContext userContext;

    /**
     * Constructs the admin lane service controller.
     *
     * @param registryService registry application service
     * @param userContext     authenticated user context
     */
    public AdminLaneServiceController(LaneServiceRegistryAppService registryService,
                                      UserContext userContext) {
        this.registryService = registryService;
        this.userContext = userContext;
    }

    /**
     * Lists all registered lane service profiles wrapped in {@code { "services": [...] }}.
     *
     * @return service profile list response
     */
    @GetMapping
    public Map<String, List<LaneServiceProfileView>> list() {
        requireAdmin();
        return Map.of("services", registryService.listServices());
    }

    /**
     * Returns a single registered lane service profile.
     *
     * @param serviceId service identifier
     * @return service profile view
     */
    @GetMapping("/{serviceId}")
    public LaneServiceProfileView get(@PathVariable("serviceId") String serviceId) {
        requireAdmin();
        return registryService.getService(serviceId);
    }

    /**
     * Creates a new lane service profile.
     *
     * @param command upsert payload
     * @return HTTP 201 with created profile view
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<LaneServiceProfileView> create(@RequestBody LaneServiceUpsertCommand command) {
        requireAdmin();
        return ResponseEntity.status(HttpStatus.CREATED).body(registryService.create(command));
    }

    /**
     * Updates an existing lane service profile.
     *
     * @param serviceId target service ID
     * @param command   upsert payload
     * @return updated profile view
     */
    @PutMapping(path = "/{serviceId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public LaneServiceProfileView update(@PathVariable("serviceId") String serviceId,
                                         @RequestBody LaneServiceUpsertCommand command) {
        requireAdmin();
        return registryService.update(serviceId, command);
    }

    /**
     * Deletes a lane service profile unless referenced by an active lane.
     *
     * @param serviceId target service ID
     * @return HTTP 204 No Content
     */
    @DeleteMapping("/{serviceId}")
    public ResponseEntity<Void> delete(@PathVariable("serviceId") String serviceId) {
        requireAdmin();
        registryService.delete(serviceId);
        return ResponseEntity.noContent().build();
    }

    /**
     * Imports service profiles from a whitelisted {@code services.json} path or inline JSON content.
     *
     * @param command import request
     * @return import summary with warnings
     */
    @PostMapping(path = "/import", consumes = MediaType.APPLICATION_JSON_VALUE)
    public LaneServiceImportResult importServices(@RequestBody LaneServiceImportCommand command) {
        requireAdmin();
        return registryService.importServices(command);
    }

    /**
     * Maps missing lane service profiles to HTTP 404.
     *
     * @param ex exception
     * @return 404 JSON body
     */
    @ExceptionHandler(LaneNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(LaneNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", ex.getMessage()));
    }

    /**
     * Maps duplicate or active-lane-referenced service conflicts to HTTP 409.
     *
     * @param ex exception
     * @return 409 JSON body
     */
    @ExceptionHandler(LaneConflictException.class)
    public ResponseEntity<Map<String, String>> handleConflict(LaneConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", ex.getMessage()));
    }

    private LoginUser requireAdmin() {
        LoginUser user = userContext.currentUser()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"));
        if (!user.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Administrator access required");
        }
        return user;
    }
}
