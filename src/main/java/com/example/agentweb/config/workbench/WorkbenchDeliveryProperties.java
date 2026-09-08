package com.example.agentweb.config.workbench;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 托管交付与交接入口开关；关闭时禁止新候选／发布／交接，不影响查停与终态对账。
 *
 * @author alex
 * @since 2026-09-08
 */
@Component
@ConfigurationProperties(prefix = "agent.workbench.delivery")
@Getter
@Setter
public class WorkbenchDeliveryProperties {

    private boolean enabled;
}
