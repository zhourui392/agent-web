package com.example.agentweb.interfaces.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.Getter;

import java.util.List;
import lombok.Setter;

/**
 * @author zhourui(V33215020)
 * @since 2026-07-22
 */
@Getter
@Setter
public class ChatRunSubmitRequest {

    @NotBlank
    private String message;

    private String resumeId;

    private Boolean recall;

    private String profileId;

    private String model;

    private String reasoningEffort;

    @Valid
    @Size(max = 8)
    private List<SubAgentTargetRequest> subAgents = List.of();

    public boolean isRecallEnabled() {
        return recall == null || recall.booleanValue();
    }
}
