package com.example.agentweb.interfaces.workbench.dto;

import com.example.agentweb.app.workbench.handoff.WorkbenchDeliveryHandoffAppService.WorkbenchDeliveryHandoffResult;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoff;
import lombok.Getter;

/**
 * 交接响应。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class DeliveryHandoffResponse {

    private final String handoffId;
    private final String targetRunId;
    private final String artifactId;
    private final long artifactRevision;
    private final long workbenchVersion;
    private final boolean replayed;
    private final String status;
    private final String failureCode;

    private DeliveryHandoffResponse(
            String handoffId, String targetRunId, String artifactId,
            long artifactRevision, long workbenchVersion, boolean replayed,
            String status, String failureCode) {
        this.handoffId = handoffId;
        this.targetRunId = targetRunId;
        this.artifactId = artifactId;
        this.artifactRevision = artifactRevision;
        this.workbenchVersion = workbenchVersion;
        this.replayed = replayed;
        this.status = status;
        this.failureCode = failureCode;
    }

    public static DeliveryHandoffResponse from(
            WorkbenchDeliveryHandoffResult result) {
        WorkbenchDeliveryHandoff handoff = result.handoff();
        return new DeliveryHandoffResponse(
                handoff.getHandoffId(),
                handoff.getTargetRunId(),
                handoff.getArtifactId(),
                handoff.getArtifactRevision(),
                result.workbenchVersion(),
                result.replayed(),
                handoff.getStatus().name(),
                handoff.getFailureCode());
    }

    public static DeliveryHandoffResponse fromHandoff(
            WorkbenchDeliveryHandoff handoff, boolean replayed) {
        return new DeliveryHandoffResponse(
                handoff.getHandoffId(),
                handoff.getTargetRunId(),
                handoff.getArtifactId(),
                handoff.getArtifactRevision(),
                0L,
                replayed,
                handoff.getStatus().name(),
                handoff.getFailureCode());
    }
}
