package com.example.agentweb.interfaces.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * 对话提交中的结构化子 agent 选择。
 *
 * @author alex
 * @since 2026-11-07
 */
@Getter
@Setter
public class SubAgentTargetRequest {

    @NotBlank
    @Size(max = 160)
    private String agentId;

    @Min(1)
    private int revision;
}
