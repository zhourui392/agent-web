package com.example.agentweb.domain.subagent;

import com.example.agentweb.domain.shared.DomainText;
import lombok.Getter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * 管理员维护的子 agent 定义、发布版本和使用授权。
 *
 * @author alex
 * @since 2026-11-07
 */
@Getter
public final class SubAgentDefinition {

    private final String id;
    private SubAgentDraftConfig draft;
    private final List<SubAgentRevision> revisions;
    private SubAgentRevision publishedRevision;
    private boolean enabled;
    private Set<String> allowedUserIds;
    private final Instant createdAt;
    private Instant updatedAt;
    private long version;

    private SubAgentDefinition(String id, SubAgentDraftConfig draft,
                               List<SubAgentRevision> revisions,
                               SubAgentRevision publishedRevision, boolean enabled,
                               Set<String> allowedUserIds, Instant createdAt,
                               Instant updatedAt, long version) {
        this.id = DomainText.require(id, "sub-agent id", 160);
        this.draft = draft;
        this.revisions = new ArrayList<SubAgentRevision>(Objects.requireNonNull(revisions));
        this.publishedRevision = publishedRevision;
        this.enabled = enabled;
        this.allowedUserIds = normalizeUsers(allowedUserIds);
        this.createdAt = DomainText.requireTime(createdAt, "sub-agent creation time");
        this.updatedAt = DomainText.requireTime(updatedAt, "sub-agent update time");
        if (version < 0L) {
            throw new IllegalArgumentException("sub-agent version must not be negative");
        }
        this.version = version;
        if (publishedRevision != null && revisions.isEmpty()) {
            throw new IllegalArgumentException("published sub-agent requires revision history");
        }
    }

    public static SubAgentDefinition create(String id, SubAgentDraftConfig draft,
                                            Instant now) {
        return new SubAgentDefinition(id, Objects.requireNonNull(draft, "sub-agent draft"),
                Collections.<SubAgentRevision>emptyList(), null, false,
                Collections.<String>emptySet(), now, now, 0L);
    }

    public static SubAgentDefinition restore(String id, SubAgentDraftConfig draft,
                                             List<SubAgentRevision> revisions,
                                             int publishedRevision, boolean enabled,
                                             Set<String> allowedUserIds,
                                             Instant createdAt, Instant updatedAt,
                                             long version) {
        List<SubAgentRevision> history = revisions == null
                ? Collections.<SubAgentRevision>emptyList() : revisions;
        SubAgentRevision current = null;
        for (SubAgentRevision revision : history) {
            if (revision.getRevision() == publishedRevision) {
                current = revision;
            }
        }
        if (publishedRevision > 0 && current == null) {
            throw new IllegalArgumentException("published sub-agent revision is unavailable");
        }
        return new SubAgentDefinition(id, draft, history, current, enabled,
                allowedUserIds, createdAt, updatedAt, version);
    }

    public void saveDraft(long expectedVersion, SubAgentDraftConfig next, Instant now) {
        requireVersion(expectedVersion);
        this.draft = Objects.requireNonNull(next, "sub-agent draft");
        touch(now);
    }

    public SubAgentRevision publish(long expectedVersion, SubAgentDraftConfig next,
                                    String publisher, Instant now) {
        requireVersion(expectedVersion);
        Objects.requireNonNull(next, "published sub-agent configuration");
        SubAgentRevision revision = new SubAgentRevision(
                revisions.size() + 1, next, next.configurationHash(), publisher, now);
        revisions.add(revision);
        publishedRevision = revision;
        draft = next;
        enabled = true;
        touch(now);
        return revision;
    }

    public void disable(long expectedVersion, Instant now) {
        requireVersion(expectedVersion);
        if (publishedRevision == null) {
            throw new IllegalArgumentException("draft sub-agent cannot be disabled");
        }
        enabled = false;
        touch(now);
    }

    public void enable(long expectedVersion, Instant now) {
        requireVersion(expectedVersion);
        if (publishedRevision == null) {
            throw new IllegalArgumentException("draft sub-agent cannot be enabled");
        }
        enabled = true;
        touch(now);
    }

    public void replaceGrants(long expectedVersion, Set<String> userIds, Instant now) {
        requireVersion(expectedVersion);
        allowedUserIds = normalizeUsers(userIds);
        touch(now);
    }

    /**
     * 校验当前版本、活动执行数量和模式引用，确认子 agent 允许被删除。
     *
     * @param expectedVersion      乐观锁期望版本
     * @param activeExecutionCount 进行中的子调用与委派总数
     * @param referencingModeNames 白名单引用该角色的编排模式显示名列表
     */
    public void requireDeletable(long expectedVersion, int activeExecutionCount,
                                 List<String> referencingModeNames) {
        requireVersion(expectedVersion);
        if (activeExecutionCount > 0) {
            throw SubAgentInUseException.activeExecutions(id, activeExecutionCount);
        }
        if (referencingModeNames != null && !referencingModeNames.isEmpty()) {
            throw SubAgentInUseException.referencedByModes(id, referencingModeNames);
        }
    }

    public boolean isAvailableTo(String userId) {
        return enabled && publishedRevision != null
                && userId != null && allowedUserIds.contains(userId);
    }

    public void requireAvailableTo(String userId) {
        if (!isAvailableTo(userId)) {
            throw new SubAgentUnavailableException(id);
        }
    }

    public List<SubAgentRevision> getRevisions() {
        return Collections.unmodifiableList(new ArrayList<SubAgentRevision>(revisions));
    }

    public Set<String> getAllowedUserIds() {
        return Collections.unmodifiableSet(new LinkedHashSet<String>(allowedUserIds));
    }

    public SubAgentRevision requireRevision(int revision) {
        for (SubAgentRevision value : revisions) {
            if (value.getRevision() == revision) {
                return value;
            }
        }
        throw new SubAgentRevisionNotFoundException(id, revision);
    }

    private void requireVersion(long expectedVersion) {
        if (version != expectedVersion) {
            throw new SubAgentVersionConflictException(id);
        }
    }

    private void touch(Instant now) {
        updatedAt = DomainText.requireTime(now, "sub-agent update time");
        if (updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("sub-agent update time precedes creation");
        }
        version++;
    }

    private static Set<String> normalizeUsers(Set<String> source) {
        if (source == null) {
            throw new IllegalArgumentException("sub-agent grants must not contain null");
        }
        Set<String> result = new TreeSet<String>();
        for (String userId : source) {
            if (userId == null) {
                throw new IllegalArgumentException("sub-agent grants must not contain null");
            }
            result.add(DomainText.require(userId, "sub-agent grant user id", 160));
        }
        return Collections.unmodifiableSet(result);
    }
}
