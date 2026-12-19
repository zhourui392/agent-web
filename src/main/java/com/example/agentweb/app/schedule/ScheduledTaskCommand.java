package com.example.agentweb.app.schedule;

import com.example.agentweb.domain.shared.AgentType;

/**
 * 创建或更新定时任务的命令对象，携带可选的执行 {@link AgentType}。
 *
 * @author zhourui
 * @since 2026-12-19
 */
public final class ScheduledTaskCommand {

    private final String name;
    private final String cronExpr;
    private final String prompt;
    private final String workingDir;
    private final AgentType agentType;

    /**
     * 构造定时任务命令。
     *
     * @param name 任务名称
     * @param cronExpr Cron 表达式
     * @param prompt 执行提示词
     * @param workingDir 工作目录
     * @param agentType 可选执行 Agent 类型
     */
    public ScheduledTaskCommand(String name, String cronExpr, String prompt,
                                String workingDir, AgentType agentType) {
        this.name = name;
        this.cronExpr = cronExpr;
        this.prompt = prompt;
        this.workingDir = workingDir;
        this.agentType = agentType;
    }

    public String getName() {
        return name;
    }

    public String getCronExpr() {
        return cronExpr;
    }

    public String getPrompt() {
        return prompt;
    }

    public String getWorkingDir() {
        return workingDir;
    }

    public AgentType getAgentType() {
        return agentType;
    }
}
