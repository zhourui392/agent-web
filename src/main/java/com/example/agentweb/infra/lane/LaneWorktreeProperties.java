package com.example.agentweb.infra.lane;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties for native multi-repository Lane worktrees ({@code agent.lane}).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
@ConfigurationProperties(prefix = "agent.lane")
@Getter
@Setter
public class LaneWorktreeProperties {

    /** Base directory under which lane integration and secondary unit worktrees are created. */
    private String worktreeRoot = "data/runtime/lanes";
}
