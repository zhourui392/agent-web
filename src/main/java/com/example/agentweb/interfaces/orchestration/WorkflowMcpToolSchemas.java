package com.example.agentweb.interfaces.orchestration;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code agent_workflow} 内置 loopback MCP 暴露的 6 个工具 JSON Schema 定义。
 *
 * @author zhourui
 * @since 2026-12-21
 */
final class WorkflowMcpToolSchemas {

    private WorkflowMcpToolSchemas() {
    }

    static List<Map<String, Object>> allTools() {
        return List.of(
                tool("list_lane_services",
                        "列出已启用的原生 Lane 服务配置、当前会话工作目录与默认工作区根目录。",
                        Map.of(), List.of()),
                tool("propose_workflow_plan",
                        "校验参数并生成待用户确认的并行任务草案；不会直接创建或启动状态机。",
                        proposeProperties(), List.of("title", "requirement_text")),
                tool("list_workflow_plans",
                        "查询当前用户的并行任务列表与四桶统计（待拍板/运行中/待验收/已归档）。",
                        listProperties(), List.of()),
                tool("get_workflow_plan",
                        "按 plan_id 查询并行任务详情（含 version、clarification 问题列表、产物与 Lane）。",
                        Map.of("plan_id", prop("string", "并行任务 ID")),
                        List.of("plan_id")),
                tool("submit_workflow_clarification",
                        "仅在用户明确要求时，代为提交 WAITING_CLARIFICATION 任务的澄清回答。",
                        clarifyProperties(), List.of("plan_id", "expected_version", "answers")),
                tool("cancel_workflow_plan",
                        "仅在用户明确要求时取消非终态并行任务（默认 release_lane=false 保留工作树）。",
                        cancelProperties(), List.of("plan_id")));
    }

    private static Map<String, Object> proposeProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("title", prop("string", "任务标题（1..120 字符）"));
        props.put("requirement_text", prop("string", "完整需求描述、验收标准与约束（1..8000 字符）"));
        props.put("workspace_root", prop("string", "可选目标工作区根目录，留空默认使用会话工作目录"));
        props.put("target_services", arrayProp("可选目标服务 ID 或仓相对路径列表", prop("string", "服务 ID 或路径")));
        props.put("hitl_policy", prop("string", "人工介入策略：TIERED / AUTO / CONSERVATIVE，默认 TIERED"));
        props.put("force_design", prop("boolean", "是否强制输出方案（禁用小功能豁免），默认 false"));
        props.put("rationale", prop("string", "可选：建议走并行任务的原因"));
        return props;
    }

    private static Map<String, Object> listProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("bucket", prop("string", "过滤分桶：ALL / ACTION_REQUIRED / RUNNING / REVIEW / ARCHIVED"));
        props.put("limit", prop("integer", "返回条数上限（1..50，默认 20）"));
        return props;
    }

    private static Map<String, Object> clarifyProperties() {
        Map<String, Object> answerProps = new LinkedHashMap<>();
        answerProps.put("question_id", prop("string", "澄清问题 ID"));
        answerProps.put("selected_option", prop("string", "选择的预设选项（可选）"));
        answerProps.put("free_text", prop("string", "自由补充文本（可选）"));
        Map<String, Object> itemSchema = new LinkedHashMap<>();
        itemSchema.put("type", "object");
        itemSchema.put("properties", answerProps);
        itemSchema.put("required", List.of("question_id"));

        Map<String, Object> props = new LinkedHashMap<>();
        props.put("plan_id", prop("string", "并行任务 ID"));
        props.put("expected_version", prop("integer", "任务当前乐观锁 version"));
        props.put("answers", arrayProp("澄清回答列表", itemSchema));
        return props;
    }

    private static Map<String, Object> cancelProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("plan_id", prop("string", "并行任务 ID"));
        props.put("expected_version", prop("integer", "可选乐观锁 version"));
        props.put("release_lane", prop("boolean", "是否同时释放 Lane 工作树，默认 false"));
        props.put("reason", prop("string", "可选取消原因"));
        return props;
    }

    private static Map<String, Object> tool(String name, String description,
                                            Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("description", description);
        entry.put("inputSchema", schema);
        return entry;
    }

    private static Map<String, Object> prop(String type, String description) {
        return Map.of("type", type, "description", description);
    }

    private static Map<String, Object> arrayProp(String description, Map<String, Object> items) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "array");
        entry.put("description", description);
        entry.put("items", items);
        return entry;
    }
}
