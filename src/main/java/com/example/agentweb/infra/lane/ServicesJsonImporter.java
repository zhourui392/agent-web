package com.example.agentweb.infra.lane;

import com.example.agentweb.app.lane.port.LaneServicesJsonParser;
import com.example.agentweb.domain.lane.LaneServiceProfile;
import com.example.agentweb.domain.worktree.WorkspacePathPolicy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parses {@code services.json} in array, {@code { "services": [...] }}, or map format
 * matching {@code ai-flow-workspace}'s {@code services.json} schema.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class ServicesJsonImporter implements LaneServicesJsonParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String DEFAULT_BASE_BRANCH = "master";

    private final WorkspacePathPolicy pathPolicy;

    /**
     * Constructs the importer.
     *
     * @param pathPolicy workspace path whitelist policy used for {@code servicesJsonPath}
     */
    public ServicesJsonImporter(WorkspacePathPolicy pathPolicy) {
        this.pathPolicy = pathPolicy;
    }

    @Override
    public ParsedServicesImport parse(String servicesJsonPath, String servicesJsonContent) {
        String rawJson = resolveJsonPayload(servicesJsonPath, servicesJsonContent);
        JsonNode root = parseJsonTree(rawJson);
        List<RawRecord> records = extractRecords(root);
        List<ImportedServiceEntry> entries = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();
        for (RawRecord record : records) {
            ImportedServiceEntry entry = parseSingleEntry(record, warnings, seenIds);
            if (entry != null) {
                entries.add(entry);
            }
        }
        return new ParsedServicesImport(entries, warnings);
    }

    private String resolveJsonPayload(String servicesJsonPath, String servicesJsonContent) {
        boolean hasPath = servicesJsonPath != null && !servicesJsonPath.isBlank();
        boolean hasContent = servicesJsonContent != null && !servicesJsonContent.isBlank();
        if (hasContent) {
            return servicesJsonContent;
        }
        if (!hasPath) {
            throw new IllegalArgumentException("Either servicesJsonPath or servicesJsonContent is required");
        }
        String validatedFile = pathPolicy.requireExistingFile(servicesJsonPath);
        try {
            return Files.readString(Path.of(validatedFile), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Failed to read services.json file: " + servicesJsonPath, ex);
        }
    }

    private JsonNode parseJsonTree(String rawJson) {
        try {
            return MAPPER.readTree(rawJson);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Invalid services.json syntax: " + ex.getMessage(), ex);
        }
    }

    private List<RawRecord> extractRecords(JsonNode root) {
        if (root == null || root.isNull()) {
            throw new IllegalArgumentException("services.json payload is empty");
        }
        List<RawRecord> records = new ArrayList<>();
        if (root.isArray()) {
            for (JsonNode item : root) {
                records.add(new RawRecord("", item));
            }
            return records;
        }
        if (!root.isObject()) {
            throw new IllegalArgumentException("Unsupported services.json root type");
        }
        JsonNode servicesNode = root.get("services");
        if (servicesNode != null) {
            if (servicesNode.isArray()) {
                for (JsonNode item : servicesNode) {
                    records.add(new RawRecord("", item));
                }
                return records;
            }
            if (servicesNode.isObject()) {
                collectObjectFields(servicesNode, records);
                return records;
            }
        }
        collectObjectFields(root, records);
        return records;
    }

    private void collectObjectFields(JsonNode obj, List<RawRecord> target) {
        Iterator<Map.Entry<String, JsonNode>> fields = obj.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            if ("_meta".equals(field.getKey()) || "desktop".equals(field.getKey())) {
                continue;
            }
            target.add(new RawRecord(field.getKey(), field.getValue()));
        }
    }

    private ImportedServiceEntry parseSingleEntry(RawRecord record,
                                                  List<String> warnings,
                                                  Set<String> seenIds) {
        JsonNode node = record.node();
        if (node == null || !node.isObject()) {
            warnings.add("Skipped invalid non-object entry: " + record.fallbackId());
            return null;
        }
        String serviceId = firstText(node, null, "serviceId", "id");
        if (serviceId == null) {
            serviceId = blankToNull(record.fallbackId());
        }
        if (serviceId == null) {
            warnings.add("Skipped entry missing serviceId/id");
            return null;
        }
        if (!seenIds.add(serviceId)) {
            warnings.add("Skipped duplicate serviceId: " + serviceId);
            return null;
        }
        JsonNode laneNode = node.get("lane");
        boolean local = !node.has("local") || node.get("local").asBoolean(true);
        String displayName = firstText(node, null, "displayName", "display_name", "name");
        String repoPath = firstText(node, null, "repoPath", "repo_path", "path");
        String baseBranch = firstText(node, laneNode, "baseBranch", "base_branch", "base");
        Integer portBase = firstInt(node, laneNode, "portBase", "port_base", "port");
        String envFile = firstText(node, laneNode, "envFile", "env_file");
        Map<String, String> envTemplates = firstStringMap(node, laneNode, "envTemplates", "env_templates", "env");
        Map<String, String> shellEnv = firstStringMap(
                node, laneNode, "shellEnvTemplates", "shell_env_templates", "shellEnv");
        List<String> l0 = firstCommandList(node, laneNode, "l0Checks", "l0_checks");
        List<String> l1 = firstCommandList(node, laneNode, "l1Checks", "l1_checks");
        List<String> l2 = firstCommandList(node, laneNode, "l2Checks", "l2_checks");
        String sharedEnvKey = firstText(node, laneNode, "sharedEnvKey", "shared_env_key");
        return new ImportedServiceEntry(
                serviceId,
                displayName == null ? serviceId : displayName,
                LaneServiceProfile.normalizeKind(firstText(node, null, "kind")),
                repoPath == null ? "" : repoPath,
                local,
                baseBranch == null ? DEFAULT_BASE_BRANCH : baseBranch,
                portBase,
                envFile,
                envTemplates,
                shellEnv,
                l0,
                l1,
                l2,
                sharedEnvKey);
    }

    private String firstText(JsonNode root, JsonNode lane, String... keys) {
        JsonNode node = firstValueNode(root, lane, keys);
        return node == null ? null : blankToNull(node.asText());
    }

    private Integer firstInt(JsonNode root, JsonNode lane, String... keys) {
        JsonNode node = firstNumberNode(root, lane, keys);
        return node == null ? null : node.intValue();
    }

    private JsonNode firstValueNode(JsonNode root, JsonNode lane, String... keys) {
        JsonNode fromLane = findInObject(lane, keys, JsonNode::isValueNode);
        return fromLane != null ? fromLane : findInObject(root, keys, JsonNode::isValueNode);
    }

    private JsonNode firstNumberNode(JsonNode root, JsonNode lane, String... keys) {
        JsonNode fromLane = findInObject(lane, keys, JsonNode::isNumber);
        return fromLane != null ? fromLane : findInObject(root, keys, JsonNode::isNumber);
    }

    private Map<String, String> firstStringMap(JsonNode root, JsonNode lane, String... keys) {
        JsonNode node = findInObject(lane, keys, JsonNode::isObject);
        if (node == null) {
            node = findInObject(root, keys, JsonNode::isObject);
        }
        return node == null ? Map.of() : toStringMap(node);
    }

    private List<String> firstCommandList(JsonNode root, JsonNode lane, String... keys) {
        JsonNode node = findInObject(lane, keys, JsonNode::isArray);
        if (node == null) {
            node = findInObject(root, keys, JsonNode::isArray);
        }
        return node == null ? List.of() : toCommandList(node);
    }

    private JsonNode findInObject(JsonNode obj,
                                  String[] keys,
                                  java.util.function.Predicate<JsonNode> matcher) {
        if (obj == null || !obj.isObject()) {
            return null;
        }
        for (String key : keys) {
            JsonNode child = obj.get(key);
            if (child != null && !child.isNull() && matcher.test(child)) {
                return child;
            }
        }
        return null;
    }

    private Map<String, String> toStringMap(JsonNode obj) {
        Map<String, String> result = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> it = obj.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> entry = it.next();
            JsonNode val = entry.getValue();
            if (val != null && !val.isNull()) {
                result.put(entry.getKey(), val.asText());
            }
        }
        return result;
    }

    private List<String> toCommandList(JsonNode arr) {
        List<String> commands = new ArrayList<>();
        for (JsonNode item : arr) {
            String formatted = formatCommandItem(item);
            if (formatted != null) {
                commands.add(formatted);
            }
        }
        return commands;
    }

    private String formatCommandItem(JsonNode item) {
        if (item == null || item.isNull()) {
            return null;
        }
        if (!item.isArray()) {
            return blankToNull(item.asText());
        }
        List<String> parts = new ArrayList<>();
        for (JsonNode token : item) {
            String text = token == null || token.isNull() ? null : blankToNull(token.asText());
            if (text != null) {
                parts.add(text);
            }
        }
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    /**
     * Raw record wrapper preserving map key fallback.
     *
     * @param fallbackId map key or empty string
     * @param node       raw JSON object node
     * @author zhourui
     * @since 2026-12-20
     */
    private record RawRecord(String fallbackId, JsonNode node) {
    }
}
