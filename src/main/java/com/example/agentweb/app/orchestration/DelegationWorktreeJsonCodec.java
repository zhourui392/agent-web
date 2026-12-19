package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.domain.orchestration.DelegationWorktree;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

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
}
