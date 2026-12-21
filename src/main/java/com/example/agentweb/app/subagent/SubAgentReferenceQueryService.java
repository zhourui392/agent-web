package com.example.agentweb.app.subagent;

import java.util.List;

/**
 * 删除子 agent 前的运行时与编排模式引用只读查询端口。
 *
 * @author zhourui
 * @since 2026-12-21
 */
public interface SubAgentReferenceQueryService {

    /**
     * 查询指定子 agent 的进行中执行数量与引用它的编排模式名称。
     *
     * @param agentId 子 agent ID
     * @return 删除前引用摘要
     */
    SubAgentDeleteReferences findDeleteReferences(String agentId);

    /**
     * 删除子 agent 前的引用摘要。
     *
     * @param activeInvocationCount 进行中的聊天子调用数量
     * @param activeDelegationCount 进行中的编排委派数量
     * @param referencingModeNames  白名单引用该角色的编排模式显示名列表
     * @since 2026-12-21
     */
    record SubAgentDeleteReferences(
            int activeInvocationCount,
            int activeDelegationCount,
            List<String> referencingModeNames) {

        /** 规范化模式名称列表为不可变副本。 */
        public SubAgentDeleteReferences {
            referencingModeNames = referencingModeNames == null
                    ? List.of() : List.copyOf(referencingModeNames);
        }

        /**
         * 返回无任何活动引用与模式引用的空摘要。
         *
         * @return 空引用摘要
         */
        public static SubAgentDeleteReferences empty() {
            return new SubAgentDeleteReferences(0, 0, List.of());
        }

        /**
         * 返回进行中的子调用与委派总数。
         *
         * @return 活动执行总数
         */
        public int totalActiveExecutions() {
            return activeInvocationCount + activeDelegationCount;
        }
    }
}
