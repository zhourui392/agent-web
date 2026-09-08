package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.shared.DomainText;

/**
 * 托管成果内容 Hash：{@code managed-artifact-content@1} 域＋契约＋规范 JSON。
 *
 * @author alex
 * @since 2026-09-08
 */
public final class ManagedArtifactContentHash {

    private static final String DOMAIN = "managed-artifact-content@1";

    private ManagedArtifactContentHash() {
    }

    public static String of(String contractId, String canonicalJson) {
        String contract = DomainText.require(contractId, "contract id", 64);
        String json = DomainText.require(canonicalJson, "canonical json", 64 * 1024);
        StringBuilder canonical = new StringBuilder();
        CanonicalHashing.appendFramed(canonical, "domain", DOMAIN);
        CanonicalHashing.appendFramed(canonical, "contractId", contract);
        CanonicalHashing.appendFramed(canonical, "canonicalJson", json);
        return CanonicalHashing.sha256(canonical.toString());
    }
}
