package com.example.agentweb.config;

import com.example.agentweb.app.workbench.delivery.RequirementsDocumentParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 托管交付解析器装配。
 *
 * @author alex
 * @since 2026-09-08
 */
@Configuration
public class WorkbenchDeliveryConfig {

    @Bean
    public RequirementsDocumentParser requirementsDocumentParser(
            ObjectMapper objectMapper) {
        return new RequirementsDocumentParser(objectMapper);
    }
}
