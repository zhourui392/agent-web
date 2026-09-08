package com.example.agentweb.infra.workbench.delivery;

import com.example.agentweb.app.workbench.delivery.WorkbenchDeliveryRecollectionService;
import com.example.agentweb.config.workbench.WorkbenchDeliveryProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 托管交付补收集调度；模式对齐 {@code ChatRunMaintenanceScheduler}。
 *
 * @author alex
 * @since 2026-09-08
 */
@Component
public class WorkbenchDeliveryCollectionScheduler {

    private final WorkbenchDeliveryProperties deliveryProperties;
    private final WorkbenchDeliveryRecollectionService recollectionService;

    public WorkbenchDeliveryCollectionScheduler(
            WorkbenchDeliveryProperties deliveryProperties,
            WorkbenchDeliveryRecollectionService recollectionService) {
        this.deliveryProperties = Objects.requireNonNull(
                deliveryProperties, "deliveryProperties");
        this.recollectionService = Objects.requireNonNull(
                recollectionService, "recollectionService");
    }

    @Scheduled(fixedDelayString =
            "${agent.workbench.delivery.recollect-delay-ms:60000}")
    public void scan() {
        if (!deliveryProperties.isEnabled()) {
            return;
        }
        recollectionService.scanUncollectedAndRetries();
    }
}
