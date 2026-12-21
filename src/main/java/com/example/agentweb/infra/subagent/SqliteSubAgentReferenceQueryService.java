package com.example.agentweb.infra.subagent;

import com.example.agentweb.app.subagent.SubAgentReferenceQueryService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 基于 SQLite 的子 agent 删除前引用只读查询实现。
 *
 * @author zhourui
 * @since 2026-12-21
 */
@Repository
public class SqliteSubAgentReferenceQueryService implements SubAgentReferenceQueryService {

    private static final String COUNT_ACTIVE_INVOCATIONS =
            "SELECT COUNT(*) FROM sub_agent_invocation "
                    + "WHERE agent_id=? AND status IN ('PENDING','RUNNING','CANCEL_REQUESTED')";

    private static final String COUNT_ACTIVE_DELEGATIONS =
            "SELECT COUNT(*) FROM agent_delegation "
                    + "WHERE agent_id=? AND status IN ('PENDING','RUNNING','SNAPSHOTTING','CANCEL_REQUESTED')";

    private static final String LIST_MODE_POLICIES =
            "SELECT display_name, orchestration_policy_json FROM chat_mode "
                    + "WHERE orchestration_policy_json IS NOT NULL AND orchestration_policy_json <> '' "
                    + "ORDER BY display_name, id";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    /**
     * 构造 SQLite 删除前引用查询服务。
     *
     * @param jdbc         SQLite JDBC 模板
     * @param objectMapper JSON 解析器
     */
    public SqliteSubAgentReferenceQueryService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public SubAgentDeleteReferences findDeleteReferences(String agentId) {
        int activeInvocations = queryCount(COUNT_ACTIVE_INVOCATIONS, agentId);
        int activeDelegations = queryCount(COUNT_ACTIVE_DELEGATIONS, agentId);
        List<String> modeNames = findReferencingModes(agentId);
        return new SubAgentDeleteReferences(activeInvocations, activeDelegations, modeNames);
    }

    private int queryCount(String sql, String agentId) {
        Integer value = jdbc.queryForObject(sql, Integer.class, agentId);
        return value == null ? 0 : value.intValue();
    }

    private List<String> findReferencingModes(String agentId) {
        Set<String> modeNames = new LinkedHashSet<String>();
        jdbc.query(LIST_MODE_POLICIES, rs -> {
            String displayName = rs.getString("display_name");
            String policyJson = rs.getString("orchestration_policy_json");
            if (referencesAgentInAllowList(policyJson, agentId)) {
                modeNames.add(displayName);
            }
        });
        return new ArrayList<String>(modeNames);
    }

    private boolean referencesAgentInAllowList(String policyJson, String agentId) {
        JsonNode root;
        try {
            root = objectMapper.readTree(policyJson);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("stored orchestration policy is invalid", failure);
        }
        if (root == null || !root.path("enabled").asBoolean(false)) {
            return false;
        }
        if (!"ALLOW_LIST".equalsIgnoreCase(root.path("roleScopeMode").asText(""))) {
            return false;
        }
        JsonNode allowedIds = root.path("allowedAgentIds");
        if (!allowedIds.isArray()) {
            return false;
        }
        for (JsonNode entry : allowedIds) {
            if (entry.isTextual() && agentId.equals(entry.asText().trim())) {
                return true;
            }
        }
        return false;
    }
}
