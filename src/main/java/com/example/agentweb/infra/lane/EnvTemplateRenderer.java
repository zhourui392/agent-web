package com.example.agentweb.infra.lane;

import com.example.agentweb.app.lane.port.LaneEnvRenderer;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renders Lane environment templates in strict order ({@code {tag}} &rarr;
 * {@code {port:<serviceId>}} &rarr; {@code {port}}), skipping keys with absent ports,
 * and merge-writes {@code .env} files while preserving unrelated entries.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class EnvTemplateRenderer implements LaneEnvRenderer {

    private static final String TAG_TOKEN = "{tag}";
    private static final String PORT_TOKEN = "{port}";
    private static final Pattern PORT_REF_PATTERN = Pattern.compile("\\{port:([^}]+)}");
    private static final Pattern ENV_LINE_KEY = Pattern.compile("^\\s*(?:export\\s+)?([A-Za-z_][A-Za-z0-9_.-]*)\\s*=.*$");

    @Override
    public RenderedEnv render(Map<String, String> templates,
                              String vibeTag,
                              Integer selfPort,
                              Map<String, Integer> allPorts) {
        if (templates == null || templates.isEmpty()) {
            return new RenderedEnv(Map.of(), List.of());
        }
        Map<String, Integer> safePorts = allPorts == null ? Map.of() : allPorts;
        Map<String, String> values = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        for (Map.Entry<String, String> entry : templates.entrySet()) {
            String key = entry.getKey();
            String template = entry.getValue();
            if (key == null || key.isBlank() || template == null) {
                continue;
            }
            String rendered = applyReplacements(template, vibeTag, selfPort, safePorts);
            if (rendered == null) {
                skipped.add(key);
            } else {
                values.put(key.trim(), rendered);
            }
        }
        return new RenderedEnv(values, skipped);
    }

    @Override
    public List<String> mergeWriteEnvFile(Path worktreeRoot, Path envFile, Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        Path safeTarget = resolveSafeTarget(worktreeRoot, envFile);
        List<String> existingLines = readExistingLines(safeTarget);
        List<String> merged = mergeLines(existingLines, values);
        try {
            if (safeTarget.getParent() != null) {
                Files.createDirectories(safeTarget.getParent());
            }
            String output = String.join(System.lineSeparator(), merged) + System.lineSeparator();
            Files.writeString(safeTarget, output, StandardCharsets.UTF_8);
            return List.copyOf(values.keySet());
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write env file: " + envFile, ex);
        }
    }

    private String applyReplacements(String template,
                                     String vibeTag,
                                     Integer selfPort,
                                     Map<String, Integer> allPorts) {
        // Step 1: {tag}
        String result = vibeTag == null ? template : template.replace(TAG_TOKEN, vibeTag);
        // Step 2: {port:<serviceId>}
        Matcher matcher = PORT_REF_PATTERN.matcher(result);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String refServiceId = matcher.group(1).trim();
            Integer refPort = allPorts.get(refServiceId);
            if (refPort == null) {
                return null;
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(String.valueOf(refPort)));
        }
        matcher.appendTail(sb);
        result = sb.toString();
        // Step 3: {port}
        if (result.contains(PORT_TOKEN)) {
            if (selfPort == null) {
                return null;
            }
            result = result.replace(PORT_TOKEN, String.valueOf(selfPort));
        }
        return result;
    }

    private Path resolveSafeTarget(Path worktreeRoot, Path envFile) {
        try {
            Path realRoot = worktreeRoot.toRealPath();
            Path rawCandidate = envFile.isAbsolute()
                    ? envFile.toAbsolutePath().normalize()
                    : realRoot.resolve(envFile).normalize();
            if (Files.isSymbolicLink(rawCandidate)) {
                throw new IllegalArgumentException("Refusing to write symlink env file: " + envFile);
            }
            Path resolvedCandidate = resolveViaExistingAncestor(rawCandidate);
            if (!resolvedCandidate.startsWith(realRoot) || resolvedCandidate.equals(realRoot)) {
                throw new IllegalArgumentException("Env file escapes worktree root: " + envFile);
            }
            return resolvedCandidate;
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot resolve env file path: " + envFile, ex);
        }
    }

    private Path resolveViaExistingAncestor(Path candidate) throws IOException {
        if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
            return candidate.toRealPath();
        }
        Path ancestor = candidate.getParent();
        while (ancestor != null && !Files.exists(ancestor, LinkOption.NOFOLLOW_LINKS)) {
            ancestor = ancestor.getParent();
        }
        if (ancestor == null) {
            throw new IllegalArgumentException("Env file has no existing ancestor: " + candidate);
        }
        Path realAncestor = ancestor.toRealPath();
        return realAncestor.resolve(ancestor.relativize(candidate)).normalize();
    }

    private List<String> readExistingLines(Path target) {
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try {
            return Files.readAllLines(target, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read existing env file: " + target, ex);
        }
    }

    private List<String> mergeLines(List<String> existingLines, Map<String, String> values) {
        List<String> result = new ArrayList<>(existingLines.size() + values.size());
        Set<String> replaced = new LinkedHashSet<>();
        for (String line : existingLines) {
            Matcher matcher = ENV_LINE_KEY.matcher(line);
            if (matcher.matches()) {
                String key = matcher.group(1);
                if (values.containsKey(key)) {
                    result.add(key + "=" + values.get(key));
                    replaced.add(key);
                    continue;
                }
            }
            result.add(line);
        }
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (!replaced.contains(entry.getKey())) {
                result.add(entry.getKey() + "=" + entry.getValue());
            }
        }
        return result;
    }
}
