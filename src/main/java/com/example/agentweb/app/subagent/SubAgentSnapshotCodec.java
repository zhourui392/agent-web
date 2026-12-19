package com.example.agentweb.app.subagent;

import com.example.agentweb.domain.subagent.SubAgentDraftConfig;

/**
 * 子 agent 配置和执行快照的持久化端口。
 *
 * @author alex
 * @since 2026-11-07
 */
public interface SubAgentSnapshotCodec {

    String writeConfig(SubAgentDraftConfig config);

    SubAgentDraftConfig readConfig(String json);

    String writeSnapshot(String agentId, int revision, String mentionName,
                         String displayName, SubAgentDraftConfig config);

    ExecutionSnapshot readSnapshot(String json);

    record ExecutionSnapshot(String agentId, int revision, String mentionName,
                             String displayName, SubAgentDraftConfig configuration) {
    }
}
