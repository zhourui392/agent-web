package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.domain.orchestration.DelegationAuditEntry;
import com.example.agentweb.domain.orchestration.DelegationFileScopePolicy;
import com.example.agentweb.domain.orchestration.DelegationWorktree;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * JSON serialization helper for delegation worktrees, runtime handles, and merge log fields.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
public class DelegationWorktreeJsonCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    private static final int MAX_EXTENSIONS_JSON_CHARS = 65_536;
    private static final TypeReference<List<DelegationAuditEntry>> AUDIT_LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> EXTENSIONS_TYPE = new TypeReference<>() {
    };

    /**
     * Serializes a {@link DelegationWorktree} value object to JSON.
     *
     * @param worktree worktree metadata
     * @return JSON string
     */
    public String writeWorktree(DelegationWorktree worktree) {
        try {
            return MAPPER.writeValueAsString(worktree);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize delegation worktree", ex);
        }
    }

    /**
     * Deserializes a stored {@link DelegationWorktree} JSON string.
     *
     * @param json stored JSON, may be {@code null} or blank
     * @return deserialized worktree or {@code null}
     */
    public DelegationWorktree readWorktree(String json) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, DelegationWorktree.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Stored delegation worktree JSON is invalid", ex);
        }
    }

    /**
     * Serializes a list of strings (such as conflicting file paths) to JSON.
     *
     * @param values string list, may be empty
     * @return JSON array string, or {@code null} when empty
     */
    public String writeStringList(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(values);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize string list", ex);
        }
    }

    /**
     * Deserializes a stored JSON string array.
     *
     * @param json stored JSON, may be {@code null}
     * @return immutable string list
     */
    public List<String> readStringList(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            List<String> values = MAPPER.readValue(json, STRING_LIST_TYPE);
            return values == null ? Collections.emptyList() : Collections.unmodifiableList(values);
        } catch (JsonProcessingException ex) {
            return Collections.emptyList();
        }
    }

    /**
     * Serializes a {@link DelegationFileScopePolicy} to JSON.
     *
     * @param policy scope policy, may be {@code null}
     * @return JSON string, or {@code null} when empty
     */
    public String writeScopePolicy(DelegationFileScopePolicy policy) {
        if (policy == null || !policy.hasRules()) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(policy);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize delegation scope policy", ex);
        }
    }

    /**
     * Deserializes a stored {@link DelegationFileScopePolicy} JSON string.
     *
     * @param json stored JSON, may be {@code null}
     * @return policy or {@code null}
     */
    public DelegationFileScopePolicy readScopePolicy(String json) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, DelegationFileScopePolicy.class);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    /**
     * Serializes captured {@link DelegationAuditEntry} records to JSON.
     *
     * @param entries audit entries, may be empty
     * @return JSON array string, or {@code null} when empty
     */
    public String writeAuditEntries(List<DelegationAuditEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(entries);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize delegation audit entries", ex);
        }
    }

    /**
     * Deserializes stored {@link DelegationAuditEntry} records from JSON.
     *
     * @param json stored JSON, may be {@code null}
     * @return immutable audit entry list
     */
    public List<DelegationAuditEntry> readAuditEntries(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            List<DelegationAuditEntry> entries = MAPPER.readValue(json, AUDIT_LIST_TYPE);
            return entries == null ? Collections.emptyList() : Collections.unmodifiableList(entries);
        } catch (JsonProcessingException ex) {
            return Collections.emptyList();
        }
    }

    /**
     * Serializes a {@link RuntimeHandle} to JSON.
     *
     * @param handle runtime handle
     * @return JSON string
     */
    public String writeHandle(RuntimeHandle handle) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("executionId", handle.getExecutionId());
        payload.put("handleId", handle.getHandleId());
        try {
            return MAPPER.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize runtime handle", ex);
        }
    }

    /**
     * Reads a persisted {@link RuntimeHandle} from JSON.
     *
     * @param json stored handle JSON, may be {@code null}
     * @return handle if present
     */
    public Optional<RuntimeHandle> readHandle(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Optional.empty();
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            String execId = node.path("executionId").asText("");
            String handleId = node.path("handleId").asText("");
            if (execId.isEmpty() || handleId.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(new RuntimeHandle(execId, handleId));
        } catch (JsonProcessingException ex) {
            return Optional.empty();
        }
    }

    /**
     * Serializes extensible delegation metadata to a bounded JSON object string.
     *
     * @param extensions extension map, may be {@code null} or empty
     * @return JSON string, or {@code null} when empty
     */
    public String writeExtensions(Map<String, Object> extensions) {
        if (extensions == null || extensions.isEmpty()) {
            return null;
        }
        try {
            String json = MAPPER.writeValueAsString(extensions);
            if (json.length() > MAX_EXTENSIONS_JSON_CHARS) {
                throw new IllegalArgumentException("Delegation extensions exceed limit: "
                        + MAX_EXTENSIONS_JSON_CHARS);
            }
            return json;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize delegation extensions", ex);
        }
    }

    /**
     * Reads stored extensible delegation metadata JSON.
     *
     * @param json stored JSON, may be {@code null}
     * @return immutable map (empty when absent or malformed)
     */
    public Map<String, Object> readExtensions(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Object> parsed = MAPPER.readValue(json, EXTENSIONS_TYPE);
            return parsed == null
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(parsed));
        } catch (JsonProcessingException ex) {
            return Collections.emptyMap();
        }
    }
}
