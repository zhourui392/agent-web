package com.example.agentweb.config;

import com.example.agentweb.config.capability.CapabilityCatalogProperties;
import com.example.agentweb.domain.capability.CapabilityArtifactRegistry;
import com.example.agentweb.infra.capability.SqliteCapabilityArtifactRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Path;
import java.time.Clock;

/**
 * 模式与交接的装配配置。
 *
 * @author alex
 * @since 2026-08-20
 */
@Configuration
@EnableConfigurationProperties(ModeSwitchProperties.class)
public class ModeConfiguration {

    /**
     * 使用同一存储读取聊天模式和子 Agent 冻结的能力版本。
     *
     * @param jdbcTemplate 归档元数据连接
     * @param objectMapper 能力文档序列化器
     * @param properties 能力归档位置
     * @param clock 记录归档时间的时钟
     * @return 能力归档
     */
    @Bean
    public CapabilityArtifactRegistry capabilityArtifactRegistry(
            JdbcTemplate jdbcTemplate, ObjectMapper objectMapper,
            CapabilityCatalogProperties properties, Clock clock) {
        return new SqliteCapabilityArtifactRegistry(
                jdbcTemplate, objectMapper, Path.of(properties.getArtifactRoot()), clock);
    }
}
