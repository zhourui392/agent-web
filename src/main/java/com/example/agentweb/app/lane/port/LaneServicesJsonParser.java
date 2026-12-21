package com.example.agentweb.app.lane.port;

import java.util.List;
import java.util.Map;

/**
 * Parser port for importing {@code services.json} from a whitelisted path or inline JSON content.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public interface LaneServicesJsonParser {

    /**
     * Parses service entries from either {@code servicesJsonPath} or {@code servicesJsonContent}.
     *
     * @param servicesJsonPath    optional absolute path inside allowed roots
     * @param servicesJsonContent optional inline JSON payload
     * @return parsed candidates and structural warnings
     */
    ParsedServicesImport parse(String servicesJsonPath, String servicesJsonContent);

    /**
     * Parsed import payload.
     *
     * @param entries  parsed service candidates
     * @param warnings skipped entries or format warnings
     * @author zhourui
     * @since 2026-12-20
     */
    record ParsedServicesImport(List<ImportedServiceEntry> entries, List<String> warnings) {
    }

    /**
     * Single service entry parsed from {@code services.json}.
     *
     * @param serviceId         service identifier
     * @param displayName       human-readable name
     * @param kind              normalized kind
     * @param repoPath          declared absolute repo path (may be blank when {@code local=false})
     * @param local             whether the service is checked out locally
     * @param baseBranch        base branch ref
     * @param portBase          optional base port
     * @param envFile           optional relative env file path
     * @param envTemplates      env file template map
     * @param shellEnvTemplates shell env template map
     * @param l0Checks          L0 commands
     * @param l1Checks          L1 commands
     * @param l2Checks          L2 commands
     * @param sharedEnvKey      optional L2 shared environment key
     * @author zhourui
     * @since 2026-12-20
     */
    record ImportedServiceEntry(String serviceId,
                                String displayName,
                                String kind,
                                String repoPath,
                                boolean local,
                                String baseBranch,
                                Integer portBase,
                                String envFile,
                                Map<String, String> envTemplates,
                                Map<String, String> shellEnvTemplates,
                                List<String> l0Checks,
                                List<String> l1Checks,
                                List<String> l2Checks,
                                String sharedEnvKey) {
    }
}
