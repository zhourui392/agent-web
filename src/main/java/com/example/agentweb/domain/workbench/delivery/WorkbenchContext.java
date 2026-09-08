package com.example.agentweb.domain.workbench.delivery;

import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * 工作台发布目录；托管成果首次发布推进 ContextVersion。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
public final class WorkbenchContext {

    private final WorkbenchId workbenchId;
    private long version;

    private WorkbenchContext(WorkbenchId workbenchId, long version) {
        this.workbenchId = Objects.requireNonNull(workbenchId, "workbench id");
        if (version < 0L) {
            throw new IllegalArgumentException("context version must not be negative");
        }
        this.version = version;
    }

    public static WorkbenchContext createEmpty(WorkbenchId workbenchId) {
        return new WorkbenchContext(workbenchId, 0L);
    }

    public static WorkbenchContext restore(WorkbenchId workbenchId, long version) {
        return new WorkbenchContext(workbenchId, version);
    }

    public void requireExactVersion(long expectedVersion) {
        if (version != expectedVersion) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.WORKBENCH_HANDOFF_VERSION_CONFLICT,
                    "workbench context version conflict");
        }
    }

    /**
     * 发布新成果版本并推进目录版本；同一候选重放应在调用前短路。
     */
    public WorkbenchContextRevision publishManagedRevision(
            WorkbenchContextCandidate candidate,
            long nextArtifactRevision,
            OwnerReference confirmedBy,
            Instant confirmedAt,
            long expectedContextVersion) {
        Objects.requireNonNull(candidate, "candidate");
        Objects.requireNonNull(confirmedBy, "confirmed by");
        candidate.requireOwnedBy(workbenchId);
        requireExactVersion(expectedContextVersion);
        WorkbenchContextRevision revision = candidate.publish(
                nextArtifactRevision, confirmedBy, confirmedAt);
        version++;
        return revision;
    }
}
