package com.example.agentweb.app.chatrun;

/**
 * 模式会话追加到基础 prompt 之外的额外 part（HANDOFF / SELECTED_CAPABILITIES）。
 *
 * <p>全部字段可空；为空时 prompt 输出与既有 Chat 行为逐字节一致。</p>
 *
 * @author alex
 * @since 2026-08-20
 */
public final class ChatRunPromptExtras {

    private final String handoffFilePath;
    private final String handoffContent;
    private final String modeCapabilityAnnouncement;
    private final String workflowToolGuidance;

    public ChatRunPromptExtras(String handoffFilePath, String handoffContent,
                               String modeCapabilityAnnouncement) {
        this(handoffFilePath, handoffContent, modeCapabilityAnnouncement, null);
    }

    /**
     * 完整构造器（含可选并行任务 MCP 工具引导）。
     *
     * @param handoffFilePath            交接文件路径
     * @param handoffContent             交接文件内容
     * @param modeCapabilityAnnouncement 模式能力声明
     * @param workflowToolGuidance       并行任务工具引导文本
     */
    public ChatRunPromptExtras(String handoffFilePath, String handoffContent,
                               String modeCapabilityAnnouncement,
                               String workflowToolGuidance) {
        this.handoffFilePath = handoffFilePath;
        this.handoffContent = handoffContent;
        this.modeCapabilityAnnouncement = modeCapabilityAnnouncement;
        this.workflowToolGuidance = workflowToolGuidance;
    }

    public static ChatRunPromptExtras none() {
        return new ChatRunPromptExtras(null, null, null, null);
    }

    public boolean isEmpty() {
        return (handoffContent == null || handoffContent.isBlank())
                && (modeCapabilityAnnouncement == null || modeCapabilityAnnouncement.isBlank())
                && (workflowToolGuidance == null || workflowToolGuidance.isBlank());
    }

    /**
     * 返回附加并行任务工具引导后的新副本。
     *
     * @param guidance 并行任务工具引导文本
     * @return 新的 extras 实例
     */
    public ChatRunPromptExtras withWorkflowToolGuidance(String guidance) {
        return new ChatRunPromptExtras(
                handoffFilePath, handoffContent, modeCapabilityAnnouncement, guidance);
    }

    public String getHandoffFilePath() {
        return handoffFilePath;
    }

    public String getHandoffContent() {
        return handoffContent;
    }

    public String getModeCapabilityAnnouncement() {
        return modeCapabilityAnnouncement;
    }

    /**
     * 返回并行任务工具引导文本。
     *
     * @return 工具引导文本或 {@code null}
     */
    public String getWorkflowToolGuidance() {
        return workflowToolGuidance;
    }
}
