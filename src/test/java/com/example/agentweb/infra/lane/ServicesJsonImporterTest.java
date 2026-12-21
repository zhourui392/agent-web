package com.example.agentweb.infra.lane;

import com.example.agentweb.app.lane.port.LaneServicesJsonParser.ImportedServiceEntry;
import com.example.agentweb.app.lane.port.LaneServicesJsonParser.ParsedServicesImport;
import com.example.agentweb.domain.worktree.WorkspacePathPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ServicesJsonImporter} covering array, wrapped, and map formats plus path whitelist checks.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class ServicesJsonImporterTest {

    private static final String AI_FLOW_SAMPLE_JSON = """
            {
              "_meta": {"env": "bj-vv-test"},
              "services": [
                {
                  "id": "vv-dine-order-service",
                  "kind": "java",
                  "local": true,
                  "path": "/ws/vv-dine-order-service",
                  "port": 9192,
                  "lane": {
                    "base": "master",
                    "l0Checks": [["mvn", "test", "-q"]],
                    "shellEnv": {"VV_VIBE_TAG": "{tag}", "VV_SERVER_PORT": "{port}"}
                  }
                },
                {
                  "id": "vv-dine-order-web",
                  "kind": "frontend",
                  "local": true,
                  "path": "/ws/vv-dine-order-web",
                  "lane": {
                    "base": "master",
                    "portBase": 8005,
                    "envFile": ".env.development.local",
                    "env": {
                      "VITE_DEV_VIBE_TAG": "{tag}",
                      "VITE_DINE_ORDER_SERVICE_URL": "http://127.0.0.1:{port:vv-dine-order-service}"
                    },
                    "l0Checks": [["npm", "test"]]
                  }
                },
                {"id": "vv-remote-only", "kind": "java", "local": false}
              ],
              "desktop": {"appPath": "/Applications/Test.app"}
            }
            """;

    @TempDir
    Path tempDir;

    @Test
    void parsesWrappedAiFlowServicesJsonFormat() {
        WorkspacePathPolicy policy = mock(WorkspacePathPolicy.class);
        ServicesJsonImporter importer = new ServicesJsonImporter(policy);

        ParsedServicesImport parsed = importer.parse(null, AI_FLOW_SAMPLE_JSON);
        assertEquals(3, parsed.entries().size());
        assertTrue(parsed.warnings().isEmpty());

        ImportedServiceEntry order = parsed.entries().get(0);
        assertEquals("vv-dine-order-service", order.serviceId());
        assertEquals(9192, order.portBase());
        assertEquals(List.of("mvn test -q"), order.l0Checks());
        assertEquals("{tag}", order.shellEnvTemplates().get("VV_VIBE_TAG"));

        ImportedServiceEntry web = parsed.entries().get(1);
        assertEquals(8005, web.portBase());
        assertEquals(".env.development.local", web.envFile());
        assertEquals("http://127.0.0.1:{port:vv-dine-order-service}",
                web.envTemplates().get("VITE_DINE_ORDER_SERVICE_URL"));

        assertFalse(parsed.entries().get(2).local());
    }

    @Test
    void parsesArrayAndMapFormats() {
        WorkspacePathPolicy policy = mock(WorkspacePathPolicy.class);
        ServicesJsonImporter importer = new ServicesJsonImporter(policy);

        ParsedServicesImport arrayParsed = importer.parse(null,
                "[{\"serviceId\":\"svc-a\",\"repoPath\":\"/a\",\"baseBranch\":\"main\"}]");
        assertEquals(1, arrayParsed.entries().size());
        assertEquals("svc-a", arrayParsed.entries().get(0).serviceId());

        ParsedServicesImport mapParsed = importer.parse(null,
                "{\"svc-b\":{\"path\":\"/b\",\"kind\":\"node\",\"portBase\":3001}}");
        assertEquals(1, mapParsed.entries().size());
        assertEquals("svc-b", mapParsed.entries().get(0).serviceId());
        assertEquals("node", mapParsed.entries().get(0).kind());
    }

    @Test
    void validatesServicesJsonPathViaWhitelistPolicy() throws Exception {
        WorkspacePathPolicy policy = mock(WorkspacePathPolicy.class);
        ServicesJsonImporter importer = new ServicesJsonImporter(policy);
        Path allowedFile = tempDir.resolve("services.json");
        Files.writeString(allowedFile, "[{\"id\":\"svc-file\",\"path\":\"/ws/svc-file\"}]", StandardCharsets.UTF_8);

        when(policy.requireExistingFile("/etc/passwd"))
                .thenThrow(new IllegalArgumentException("Path out of allowed roots"));
        assertThrows(IllegalArgumentException.class, () -> importer.parse("/etc/passwd", null));

        when(policy.requireExistingFile(allowedFile.toString())).thenReturn(allowedFile.toString());
        ParsedServicesImport parsed = importer.parse(allowedFile.toString(), null);
        assertEquals(1, parsed.entries().size());
        assertEquals("svc-file", parsed.entries().get(0).serviceId());
    }
}
