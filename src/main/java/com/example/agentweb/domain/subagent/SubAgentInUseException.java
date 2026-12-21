package com.example.agentweb.domain.subagent;

import java.util.List;

/**
 * 子 agent 正在被进行中的执行任务或编排模式白名单引用，暂不可删除。
 *
 * @author zhourui
 * @since 2026-12-21
 */
public final class SubAgentInUseException extends RuntimeException {

    private final String agentId;

    private SubAgentInUseException(String agentId, String message) {
        super(message);
        this.agentId = agentId;
    }

    /**
     * 构造因存在进行中执行任务而拒绝删除的异常。
     *
     * @param agentId     子 agent ID
     * @param activeCount 进行中的执行任务数量
     * @return 异常实例
     */
    public static SubAgentInUseException activeExecutions(String agentId, int activeCount) {
        return new SubAgentInUseException(agentId,
                "该子 agent 仍有 " + activeCount + " 个进行中的执行任务，请等待完成或停止后再删除");
    }

    /**
     * 构造因仍被编排模式白名单引用而拒绝删除的异常。
     *
     * @param agentId   子 agent ID
     * @param modeNames 引用该角色的编排模式名称列表
     * @return 异常实例
     */
    public static SubAgentInUseException referencedByModes(
            String agentId, List<String> modeNames) {
        return new SubAgentInUseException(agentId,
                "该子 agent 仍被编排模式引用（" + String.join("、", modeNames)
                        + "），请先在模式管理中移除引用或删除对应模式");
    }

    /**
     * 返回被拒绝删除的子 agent ID。
     *
     * @return 子 agent ID
     */
    public String getAgentId() {
        return agentId;
    }
}
