package com.example.agentweb.domain.subagent;

import java.util.Locale;

/**
 * 子 agent 的工作区访问分级。
 *
 * <p>{@link #INHERIT_YOLO} 用于兼容一期存量角色定义与历史发布快照；
 * 新建角色可显式限定为 {@link #READ_ONLY} 或 {@link #ISOLATED_WRITE}。</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
public enum SubAgentWorkspaceAccess {
    READ_ONLY("READ_ONLY"),
    ISOLATED_WRITE("ISOLATED_WRITE"),
    INHERIT_YOLO("YOLO");

    private final String permissionModeLabel;

    SubAgentWorkspaceAccess(String permissionModeLabel) {
        this.permissionModeLabel = permissionModeLabel;
    }

    /**
     * 解析原始分级字符串；空值回退到 {@link #INHERIT_YOLO} 以兼容存量数据。
     *
     * @param raw 原始输入值，可为 {@code null} 或空白
     * @return 解析后的工作区访问分级
     * @throws IllegalArgumentException 当输入非空且不是合法枚举值时抛出
     */
    public static SubAgentWorkspaceAccess fromStringOrDefault(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return INHERIT_YOLO;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (SubAgentWorkspaceAccess value : values()) {
            if (value.name().equals(normalized)) {
                return value;
            }
        }
        throw new IllegalArgumentException("unsupported sub-agent workspace access: " + raw);
    }

    /**
     * 返回对外目录展示的权限模式标签（存量 {@link #INHERIT_YOLO} 保持 {@code YOLO}）。
     *
     * @return 权限模式标签
     */
    public String permissionModeLabel() {
        return permissionModeLabel;
    }
}
