package com.example.agentweb.interfaces.subagent.admin;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 子 agent 用户授权替换请求。
 *
 * @author alex
 * @since 2026-11-07
 */
@Getter
@Setter
public class SubAgentGrantRequest {

    @NotNull
    private Set<String> userIds = new LinkedHashSet<String>();
}
