package com.example.agentweb.infra.subagent;

import com.example.agentweb.config.subagent.SubAgentConfiguration;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

/**
 * 子 agent 仓储与 JSON 端口的生产装配测试。
 *
 * @author alex
 * @since 2026-11-07
 */
class SubAgentConfigurationTest {

    @Test
    void springCanWireSqliteRepositoriesFromThePublishedCodecPort() {
        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(Wiring.class)) {
            assertNotNull(context.getBean(SqliteSubAgentRepository.class));
            assertNotNull(context.getBean(SqliteSubAgentInvocationRepository.class));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Import(SubAgentConfiguration.class)
    @ComponentScan(basePackageClasses = SqliteSubAgentRepository.class)
    static class Wiring {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        JdbcTemplate jdbcTemplate() {
            return mock(JdbcTemplate.class);
        }
    }
}
