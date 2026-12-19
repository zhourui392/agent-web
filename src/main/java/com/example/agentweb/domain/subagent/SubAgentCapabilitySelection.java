package com.example.agentweb.domain.subagent;

import com.example.agentweb.domain.shared.DomainText;
import lombok.EqualsAndHashCode;
import lombok.Getter;

/**
 * 子 agent 草稿中引用的带版本 Skill 或 MCP Server。
 *
 * @author alex
 * @since 2026-11-07
 */
@Getter
@EqualsAndHashCode
public final class SubAgentCapabilitySelection {

    private final String identifier;
    private final String version;
    private final boolean required;
    private final String artifactHash;

    public SubAgentCapabilitySelection(String identifier, String version, boolean required) {
        this(identifier, version, required, null);
    }

    public SubAgentCapabilitySelection(String identifier, String version, boolean required,
                                       String artifactHash) {
        this.identifier = DomainText.require(identifier, "sub-agent capability identifier", 160);
        this.version = DomainText.require(version, "sub-agent capability version", 80);
        this.required = required;
        this.artifactHash = artifactHash == null || artifactHash.trim().isEmpty()
                ? null : DomainText.requireSha256(
                        artifactHash, "sub-agent capability artifact hash");
    }

    public SubAgentCapabilitySelection withArtifactHash(String hash) {
        return new SubAgentCapabilitySelection(identifier, version, required, hash);
    }
}
