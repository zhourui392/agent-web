package com.example.agentweb.domain.subagent;

import com.example.agentweb.domain.shared.DomainText;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * 子 agent 的不可变发布版本。
 *
 * @author alex
 * @since 2026-11-07
 */
@Getter
@EqualsAndHashCode
public final class SubAgentRevision {

    private final int revision;
    private final SubAgentDraftConfig configuration;
    private final String configurationHash;
    private final String publishedBy;
    private final Instant publishedAt;

    public SubAgentRevision(int revision, SubAgentDraftConfig configuration,
                            String configurationHash, String publishedBy,
                            Instant publishedAt) {
        if (revision < 1) {
            throw new IllegalArgumentException("sub-agent revision must be positive");
        }
        this.revision = revision;
        this.configuration = Objects.requireNonNull(configuration, "sub-agent configuration");
        if (!configuration.hasCredentialReference() || !configurationHash.equals(
                configuration.configurationHash())) {
            throw new IllegalArgumentException("published sub-agent configuration is incomplete or drifted");
        }
        this.configurationHash = DomainText.requireSha256(
                configurationHash, "sub-agent configuration hash");
        this.publishedBy = DomainText.require(publishedBy, "sub-agent publisher", 160);
        this.publishedAt = DomainText.requireTime(publishedAt, "sub-agent publish time");
    }
}
