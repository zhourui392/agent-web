package com.example.agentweb.config.subagent;

import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.infra.subagent.SubAgentJsonCodec;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 子 agent 持久化与执行契约装配。
 *
 * @author alex
 * @since 2026-11-07
 */
@Configuration(proxyBeanMethods = false)
public class SubAgentConfiguration {

    @Bean
    public SubAgentSnapshotCodec subAgentSnapshotCodec(ObjectMapper objectMapper) {
        return new SubAgentJsonCodec(objectMapper);
    }
}
