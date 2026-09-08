package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.shared.DomainText;
import com.example.agentweb.domain.workbench.WorkbenchId;

/**
 * 阶段固定输入绑定 Hash：{@code workbench-stage-input@1}。
 *
 * @author alex
 * @since 2026-09-08
 */
public final class StageRunInputBindingHash {

    private static final String DOMAIN = "workbench-stage-input@1";

    private StageRunInputBindingHash() {
    }

    public static String of(
            WorkbenchId workbenchId,
            String targetStageInstanceIdentifier,
            long targetConversationGeneration,
            ManagedArtifactSourceKind sourceKind,
            String artifactId,
            long revision,
            String contentHash) {
        StringBuilder canonical = new StringBuilder();
        CanonicalHashing.appendFramed(canonical, "domain", DOMAIN);
        CanonicalHashing.appendFramed(
                canonical, "workbenchId", workbenchId.getValue());
        CanonicalHashing.appendFramed(
                canonical, "targetStageInstanceIdentifier",
                DomainText.require(
                        targetStageInstanceIdentifier,
                        "target stage instance", 128));
        CanonicalHashing.appendFramed(
                canonical, "targetConversationGeneration",
                Long.valueOf(targetConversationGeneration));
        CanonicalHashing.appendFramed(
                canonical, "sourceKind", sourceKind.name());
        CanonicalHashing.appendFramed(
                canonical, "artifactId",
                DomainText.require(artifactId, "artifact id", 128));
        CanonicalHashing.appendFramed(
                canonical, "revision", Long.valueOf(revision));
        CanonicalHashing.appendFramed(
                canonical, "contentHash",
                DomainText.requireSha256(contentHash, "content hash"));
        return CanonicalHashing.sha256(canonical.toString());
    }
}
