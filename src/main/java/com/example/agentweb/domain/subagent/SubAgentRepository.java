package com.example.agentweb.domain.subagent;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 子 agent 定义写侧仓储。
 *
 * @author alex
 * @since 2026-11-07
 */
public interface SubAgentRepository {

    Optional<SubAgentDefinition> findById(String id);

    Optional<SubAgentDefinition> findByMentionName(String mentionName);

    List<SubAgentDefinition> findAll();

    void save(SubAgentDefinition definition);

    void replaceGrants(String agentId, Set<String> userIds,
                       String grantedBy, Instant grantedAt);

    /**
     * 按乐观锁版本删除子 agent 定义及其版本与授权记录。
     *
     * @param id              子 agent ID
     * @param expectedVersion 乐观锁期望版本
     */
    void delete(String id, long expectedVersion);
}
