package com.example.agentweb.interfaces.subagent;

import com.example.agentweb.app.subagent.SubAgentQueryService;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 当前用户可用子 agent 的安全选择器。
 *
 * @author alex
 * @since 2026-11-07
 */
@RestController
@RequestMapping(path = "/api/sub-agents", produces = MediaType.APPLICATION_JSON_VALUE)
public class SubAgentCatalogController {

    private final SubAgentQueryService queryService;
    private final CurrentUserProvider currentUserProvider;

    public SubAgentCatalogController(
            SubAgentQueryService queryService,
            CurrentUserProvider currentUserProvider) {
        this.queryService = queryService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public List<Map<String, Object>> available(
            @RequestParam(value = "surface", defaultValue = "CHAT") String surface) {
        if (!"CHAT".equalsIgnoreCase(surface)) {
            throw new IllegalArgumentException("unsupported sub-agent surface");
        }
        return queryService.findAvailable(currentUserProvider.currentUserId())
                .stream().map(this::response).toList();
    }

    private Map<String, Object> response(SubAgentQueryService.AvailableSubAgent available) {
        SubAgentDefinition definition = available.definition();
        SubAgentDraftConfig config = available.revision().getConfiguration();
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("agentId", definition.getId());
        response.put("mentionName", config.getMentionName());
        response.put("displayName", config.getDisplayName());
        response.put("description", config.getDescription());
        response.put("revision", available.revision().getRevision());
        response.put("engine", "CODEX_CLI");
        response.put("permissionMode", "YOLO");
        response.put("model", config.getModel());
        response.put("reasoningEffort", config.getReasoningEffort());
        response.put("contextWindowTokens", config.getContextWindowTokens());
        response.put("skills", config.getSkills().stream().map(value -> Map.of(
                "identifier", value.getIdentifier(), "version", value.getVersion())).toList());
        response.put("mcpServers", config.getMcpServers().stream().map(value -> Map.of(
                "identifier", value.getIdentifier(), "version", value.getVersion())).toList());
        return response;
    }
}
