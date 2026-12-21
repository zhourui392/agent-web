package com.example.agentweb.app.orchestration.chatmcp;

import java.util.List;

/**
 * 模型发起的并行任务草案建议参数。
 *
 * @param title           任务标题
 * @param requirementText 需求描述
 * @param workspaceRoot   可选目标工作区根目录
 * @param targetServices  可选目标服务 ID 或仓相对路径列表
 * @param hitlPolicy      可选人工介入策略
 * @param forceDesign     是否强制输出方案
 * @param rationale       可选拆分或并行执行理由
 * @author zhourui
 * @since 2026-12-21
 */
public record ProposeWorkflowDraftCommand(
        String title,
        String requirementText,
        String workspaceRoot,
        List<String> targetServices,
        String hitlPolicy,
        Boolean forceDesign,
        String rationale) {
}
