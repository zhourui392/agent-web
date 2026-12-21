package com.example.agentweb.app.lane.port;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Port for rendering {@code {tag}}, {@code {port:<serviceId>}}, and {@code {port}} templates
 * and merge-writing {@code .env} files inside lane worktrees.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public interface LaneEnvRenderer {

    /**
     * Renders template values in strict order: {@code {tag}}, {@code {port:<serviceId>}}, {@code {port}}.
     * Keys referencing absent ports are omitted and reported in {@link RenderedEnv#skippedKeys()}.
     *
     * @param templates raw key-to-template mapping
     * @param vibeTag   lane vibe-tag
     * @param selfPort  service's own offset port, or {@code null}
     * @param allPorts  offset port map of all services in the lane
     * @return rendered values and skipped keys
     */
    RenderedEnv render(Map<String, String> templates,
                       String vibeTag,
                       Integer selfPort,
                       Map<String, Integer> allPorts);

    /**
     * Merge-writes rendered key/value pairs into {@code envFile}, preserving unrelated keys and comments.
     *
     * @param worktreeRoot canonical worktree root used for symlink/traversal guard
     * @param envFile      target env file path inside {@code worktreeRoot}
     * @param values       rendered key/value pairs to merge
     * @return keys written into the file
     */
    List<String> mergeWriteEnvFile(Path worktreeRoot, Path envFile, Map<String, String> values);

    /**
     * Outcome of template rendering.
     *
     * @param values      rendered key/value pairs
     * @param skippedKeys keys omitted due to missing port references
     * @author zhourui
     * @since 2026-12-20
     */
    record RenderedEnv(Map<String, String> values, List<String> skippedKeys) {
    }
}
