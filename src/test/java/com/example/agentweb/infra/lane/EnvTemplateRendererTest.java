package com.example.agentweb.infra.lane;

import com.example.agentweb.app.lane.port.LaneEnvRenderer.RenderedEnv;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link EnvTemplateRenderer} covering T4 template ordering and merge-write safety.
 *
 * @author zhourui
 * @since 2026-12-20
 */
class EnvTemplateRendererTest {

    @TempDir
    Path tempDir;

    private final EnvTemplateRenderer renderer = new EnvTemplateRenderer();

    @Test
    void rendersTemplatesInStrictOrderAndSkipsMissingPorts() {
        Map<String, String> templates = new LinkedHashMap<>();
        templates.put("APP_VIBE_TAG", "{tag}");
        templates.put("VITE_DEV_PORT", "{port}");
        templates.put("VITE_ORDER_URL", "http://127.0.0.1:{port:vv-dine-order-service}?tag={tag}");
        templates.put("VITE_ABSENT_URL", "http://127.0.0.1:{port:vv-not-present}");

        RenderedEnv rendered = renderer.render(
                templates, "vv-lane-a", 8015, Map.of("vv-dine-order-service", 9202));

        assertEquals("vv-lane-a", rendered.values().get("APP_VIBE_TAG"));
        assertEquals("8015", rendered.values().get("VITE_DEV_PORT"));
        assertEquals("http://127.0.0.1:9202?tag=vv-lane-a", rendered.values().get("VITE_ORDER_URL"));
        assertFalse(rendered.values().containsKey("VITE_ABSENT_URL"));
        assertEquals(List.of("VITE_ABSENT_URL"), rendered.skippedKeys());

        RenderedEnv noSelfPort = renderer.render(Map.of("PORT", "{port}"), "vv-lane-a", null, Map.of());
        assertTrue(noSelfPort.values().isEmpty());
        assertEquals(List.of("PORT"), noSelfPort.skippedKeys());
    }

    @Test
    void mergeWritePreservesUnrelatedKeysAndUpdatesMatchingKeys() throws Exception {
        Path wtRoot = tempDir.resolve("wt");
        Files.createDirectories(wtRoot);
        Path envFile = wtRoot.resolve(".env.local");
        Files.writeString(envFile, "# keep comment\nEXISTING_KEY=keep\nAPP_VIBE_TAG=old-tag\n",
                StandardCharsets.UTF_8);

        Map<String, String> values = new LinkedHashMap<>();
        values.put("APP_VIBE_TAG", "vv-new-tag");
        values.put("VITE_ORDER_URL", "http://127.0.0.1:9202");

        List<String> keys = renderer.mergeWriteEnvFile(wtRoot, envFile, values);
        assertEquals(List.of("APP_VIBE_TAG", "VITE_ORDER_URL"), keys);

        String content = Files.readString(envFile, StandardCharsets.UTF_8);
        assertTrue(content.contains("# keep comment"));
        assertTrue(content.contains("EXISTING_KEY=keep"));
        assertTrue(content.contains("APP_VIBE_TAG=vv-new-tag"));
        assertFalse(content.contains("old-tag"));
        assertTrue(content.contains("VITE_ORDER_URL=http://127.0.0.1:9202"));
    }

    @Test
    void mergeWriteRejectsTraversalAndSymlinkTargets() throws Exception {
        Path wtRoot = tempDir.resolve("wt");
        Files.createDirectories(wtRoot);
        Path outside = tempDir.resolve("outside.env");
        Files.writeString(outside, "SECRET=1\n", StandardCharsets.UTF_8);

        assertThrows(IllegalArgumentException.class, () -> renderer.mergeWriteEnvFile(
                wtRoot, wtRoot.resolve("../outside.env"), Map.of("A", "1")));

        Path symlink = wtRoot.resolve(".env.local");
        Files.createSymbolicLink(symlink, outside);
        assertThrows(IllegalArgumentException.class, () -> renderer.mergeWriteEnvFile(
                wtRoot, symlink, Map.of("A", "1")));
    }
}
