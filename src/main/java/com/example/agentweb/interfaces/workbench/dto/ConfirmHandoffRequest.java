package com.example.agentweb.interfaces.workbench.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * 确认候选并交接请求。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
@Setter
public class ConfirmHandoffRequest {

    @NotBlank
    @Size(max = 128)
    private String candidateId;

    @NotNull
    @Min(0)
    private Long candidateVersion;

    @NotNull
    @Min(0)
    private Long expectedContextVersion;

    @NotBlank
    @Size(max = 128)
    private String targetStageInstanceIdentifier;

    @NotNull
    @Min(1)
    private Long targetConversationGeneration;

    @Size(max = 64)
    private String runMode;
}
