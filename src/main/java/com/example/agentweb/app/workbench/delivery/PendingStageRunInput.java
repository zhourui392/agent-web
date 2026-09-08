package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.domain.shared.DomainText;
import com.example.agentweb.domain.workbench.delivery.BoundStageInputContent;
import lombok.Getter;

import java.util.Objects;

/**
 * 交接提交事务内待写入的 StageRunInput 草案。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class PendingStageRunInput {

    private final BoundStageInputContent boundContent;
    private final String targetStageInstanceIdentifier;
    private final long targetConversationGeneration;
    private final String handoffId;

    public PendingStageRunInput(
            BoundStageInputContent boundContent,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration,
            String handoffId) {
        this.boundContent = Objects.requireNonNull(
                boundContent, "bound content");
        this.targetStageInstanceIdentifier = DomainText.require(
                targetStageInstanceIdentifier, "target stage instance", 128);
        if (targetConversationGeneration < 1L) {
            throw new IllegalArgumentException(
                    "target conversation generation must be positive");
        }
        this.targetConversationGeneration = targetConversationGeneration;
        this.handoffId = DomainText.require(handoffId, "handoff id", 128);
    }
}
