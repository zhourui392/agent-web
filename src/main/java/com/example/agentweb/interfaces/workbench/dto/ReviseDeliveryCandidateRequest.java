package com.example.agentweb.interfaces.workbench.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * 用户修订交付候选请求：完整契约正文。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
@Setter
public class ReviseDeliveryCandidateRequest {

    @NotBlank
    @Size(max = 65536)
    private String canonicalJson;

    @Size(max = 256)
    private String title;

    @Size(max = 2048)
    private String summary;
}
