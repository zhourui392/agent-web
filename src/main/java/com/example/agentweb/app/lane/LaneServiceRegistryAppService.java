package com.example.agentweb.app.lane;

import com.example.agentweb.app.lane.LaneModels.LaneServiceImportCommand;
import com.example.agentweb.app.lane.LaneModels.LaneServiceImportResult;
import com.example.agentweb.app.lane.LaneModels.LaneServiceProfileView;
import com.example.agentweb.app.lane.LaneModels.LaneServiceUpsertCommand;
import com.example.agentweb.app.lane.port.LaneServicesJsonParser;
import com.example.agentweb.app.lane.port.LaneServicesJsonParser.ImportedServiceEntry;
import com.example.agentweb.app.lane.port.LaneServicesJsonParser.ParsedServicesImport;
import com.example.agentweb.domain.lane.LaneConflictException;
import com.example.agentweb.domain.lane.LaneNotFoundException;
import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.lane.LaneServiceProfileRepository;
import com.example.agentweb.domain.lane.LaneSlotAllocator;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.domain.lane.LaneWorkspaceRepository;
import com.example.agentweb.domain.worktree.WorkspacePathPolicy;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Admin application service for managing {@link LaneServiceProfile} entries and importing
 * {@code services.json} files with strict path whitelist validation.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Service
public class LaneServiceRegistryAppService {

    private final LaneServiceProfileRepository profileRepository;
    private final LaneWorkspaceRepository laneRepository;
    private final LaneServicesJsonParser jsonParser;
    private final WorkspacePathPolicy pathPolicy;
    private final Clock clock;

    /**
     * Constructs the registry service.
     *
     * @param profileRepository profile repository
     * @param laneRepository    lane workspace repository (for delete reference guard)
     * @param jsonParser        services.json parser port
     * @param pathPolicy        workspace path whitelist policy
     * @param clock             system clock
     */
    public LaneServiceRegistryAppService(LaneServiceProfileRepository profileRepository,
                                         LaneWorkspaceRepository laneRepository,
                                         LaneServicesJsonParser jsonParser,
                                         WorkspacePathPolicy pathPolicy,
                                         Clock clock) {
        this.profileRepository = profileRepository;
        this.laneRepository = laneRepository;
        this.jsonParser = jsonParser;
        this.pathPolicy = pathPolicy;
        this.clock = clock;
    }

    /**
     * Lists all registered lane service profiles.
     *
     * @return list of views
     */
    public List<LaneServiceProfileView> listServices() {
        return profileRepository.findAll().stream()
                .map(LaneServiceProfileView::from)
                .toList();
    }

    /**
     * Retrieves a single lane service profile.
     *
     * @param serviceId service ID
     * @return profile view
     */
    public LaneServiceProfileView getService(String serviceId) {
        LaneServiceProfile profile = profileRepository.findById(serviceId)
                .orElseThrow(() -> new LaneNotFoundException("Lane service not found: " + serviceId));
        return LaneServiceProfileView.from(profile);
    }

    /**
     * Creates a new service profile after validating its repository path against allowed roots.
     *
     * @param command upsert payload
     * @return created view
     */
    public LaneServiceProfileView create(LaneServiceUpsertCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("Request body must not be null");
        }
        String validatedRepo = pathPolicy.requireExistingDirectory(command.repoPath());
        if (profileRepository.findById(command.serviceId()).isPresent()) {
            throw new LaneConflictException("Lane service already exists: " + command.serviceId());
        }
        Instant now = clock.instant();
        LaneServiceProfile profile = buildProfile(command.serviceId(), command, validatedRepo, now, now);
        profileRepository.save(profile);
        return LaneServiceProfileView.from(profile);
    }

    /**
     * Updates an existing service profile after validating its repository path against allowed roots.
     *
     * @param serviceId path service ID
     * @param command   upsert payload
     * @return updated view
     */
    public LaneServiceProfileView update(String serviceId, LaneServiceUpsertCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("Request body must not be null");
        }
        LaneServiceProfile existing = profileRepository.findById(serviceId)
                .orElseThrow(() -> new LaneNotFoundException("Lane service not found: " + serviceId));
        String validatedRepo = pathPolicy.requireExistingDirectory(command.repoPath());
        Instant now = clock.instant();
        LaneServiceProfile updated = buildProfile(serviceId, command, validatedRepo, existing.getCreatedAt(), now);
        profileRepository.update(updated);
        return LaneServiceProfileView.from(updated);
    }

    /**
     * Deletes a service profile unless referenced by any active lane workspace.
     *
     * @param serviceId service ID
     */
    public void delete(String serviceId) {
        if (profileRepository.findById(serviceId).isEmpty()) {
            throw new LaneNotFoundException("Lane service not found: " + serviceId);
        }
        for (LaneWorkspace active : laneRepository.findActive()) {
            if (active.referencesService(serviceId)) {
                throw new LaneConflictException(
                        "Cannot delete lane service referenced by active lane: " + active.getLaneId());
            }
        }
        profileRepository.deleteById(serviceId);
    }

    /**
     * Parses and upserts service profiles from {@code services.json}.
     *
     * @param command path or inline JSON content
     * @return import summary with warnings
     */
    public LaneServiceImportResult importServices(LaneServiceImportCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("Import request must not be null");
        }
        ParsedServicesImport parsed = jsonParser.parse(command.servicesJsonPath(), command.servicesJsonContent());
        List<String> warnings = new ArrayList<>(parsed.warnings());
        int imported = 0;
        int updated = 0;
        Instant now = clock.instant();
        for (ImportedServiceEntry entry : parsed.entries()) {
            if (!entry.local() && (entry.repoPath() == null || entry.repoPath().isBlank())) {
                warnings.add("Skipped non-local service without path: " + entry.serviceId());
                continue;
            }
            String validatedRepo = pathPolicy.requireExistingDirectory(entry.repoPath());
            Optional<LaneServiceProfile> existing = profileRepository.findById(entry.serviceId());
            LaneServiceProfile profile = LaneServiceProfile.builder()
                    .serviceId(entry.serviceId())
                    .displayName(entry.displayName())
                    .kind(entry.kind())
                    .repoPath(validatedRepo)
                    .baseBranch(entry.baseBranch())
                    .portBase(entry.portBase())
                    .envFile(entry.envFile())
                    .envTemplates(entry.envTemplates())
                    .shellEnvTemplates(entry.shellEnvTemplates())
                    .l0Checks(entry.l0Checks())
                    .l1Checks(entry.l1Checks())
                    .l2Checks(entry.l2Checks())
                    .sharedEnvKey(entry.sharedEnvKey())
                    .enabled(true)
                    .createdAt(existing.map(LaneServiceProfile::getCreatedAt).orElse(now))
                    .updatedAt(now)
                    .build();
            if (existing.isPresent()) {
                profileRepository.update(profile);
                updated++;
            } else {
                profileRepository.save(profile);
                imported++;
            }
        }
        List<LaneServiceProfile> all = profileRepository.findAll();
        warnings.addAll(LaneSlotAllocator.detectMissingPortReferences(all));
        warnings.addAll(LaneSlotAllocator.detectPortBaseModuloCollisions(all));
        return new LaneServiceImportResult(
                imported, updated, warnings, all.stream().map(LaneServiceProfileView::from).toList());
    }

    private LaneServiceProfile buildProfile(String serviceId,
                                            LaneServiceUpsertCommand command,
                                            String validatedRepo,
                                            Instant createdAt,
                                            Instant updatedAt) {
        return LaneServiceProfile.builder()
                .serviceId(serviceId)
                .displayName(command.displayName())
                .kind(command.kind())
                .repoPath(validatedRepo)
                .baseBranch(command.baseBranch())
                .portBase(command.portBase())
                .envFile(command.envFile())
                .envTemplates(command.envTemplates())
                .shellEnvTemplates(command.shellEnvTemplates())
                .l0Checks(command.l0Checks())
                .l1Checks(command.l1Checks())
                .l2Checks(command.l2Checks())
                .sharedEnvKey(command.sharedEnvKey())
                .enabled(command.enabled() == null || command.enabled())
                .createdAt(createdAt)
                .updatedAt(updatedAt)
                .build();
    }
}
