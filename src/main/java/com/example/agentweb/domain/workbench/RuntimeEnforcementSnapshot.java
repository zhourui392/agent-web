package com.example.agentweb.domain.workbench;

import com.example.agentweb.domain.shared.DomainText;
import com.example.agentweb.domain.workspace.RepositoryScope;
import com.example.agentweb.domain.workspace.ResolvedRepository;
import lombok.Getter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Runtime 实际执行边界的不可变摘要；Workspace 父目录不是可写根。
 *
 * <p>{@code runtime-enforcement@2} 额外冻结 {@code runtimeSelectionHash}；
 * 无 schema／{@code @1} 的历史 JSON 不含该 Hash。</p>
 *
 * @author alex
 * @since 2026-08-01
 */
@Getter
public final class RuntimeEnforcementSnapshot {

    public static final String SCHEMA_V1 = "runtime-enforcement@1";
    public static final String SCHEMA_V2 = "runtime-enforcement@2";

    private final String schema;
    private final String runtime;
    private final String runtimeVersion;
    private final String repositoryScopeHash;
    private final String primaryRepositoryKey;
    private final RunMode runMode;
    private final List<String> writableRepositoryKeys;
    private final long timeoutSeconds;
    private final long outputLimitBytes;
    private final String runtimeSelectionHash;

    private RuntimeEnforcementSnapshot(
            String schema, String runtime, String runtimeVersion,
            String repositoryScopeHash, String primaryRepositoryKey,
            RunMode runMode, List<String> writableRepositoryKeys,
            long timeoutSeconds, long outputLimitBytes,
            String runtimeSelectionHash) {
        this.schema = normalizeSchema(schema);
        this.runtime = DomainText.require(runtime, "runtime name", 128);
        this.runtimeVersion = DomainText.require(
                runtimeVersion, "runtime version", 128);
        this.repositoryScopeHash = DomainText.requireSha256(
                repositoryScopeHash, "runtime repository scope hash");
        this.primaryRepositoryKey = DomainText.require(
                primaryRepositoryKey, "runtime primary repository key", 512);
        if (runMode == null) {
            throw new IllegalArgumentException("runtime run mode must not be null");
        }
        this.runMode = runMode;
        this.writableRepositoryKeys = normalizeRepositories(writableRepositoryKeys);
        if (!runMode.modifiesWorkspace() && !this.writableRepositoryKeys.isEmpty()) {
            throw new IllegalArgumentException(
                    "read-only runtime must not contain writable repositories");
        }
        if (timeoutSeconds < 1L || outputLimitBytes < 1L) {
            throw new IllegalArgumentException(
                    "runtime timeout and output limit must be positive");
        }
        this.timeoutSeconds = timeoutSeconds;
        this.outputLimitBytes = outputLimitBytes;
        this.runtimeSelectionHash = normalizeSelectionHash(
                this.schema, runtimeSelectionHash);
    }

    public static RuntimeEnforcementSnapshot readOnly(
            String runtime, String runtimeVersion, String repositoryScopeHash,
            String primaryRepositoryKey, long timeoutSeconds, long outputLimitBytes) {
        return new RuntimeEnforcementSnapshot(
                SCHEMA_V1, runtime, runtimeVersion, repositoryScopeHash,
                primaryRepositoryKey, RunMode.DISCUSS_READ_ONLY,
                Collections.<String>emptyList(),
                timeoutSeconds, outputLimitBytes, null);
    }

    public static RuntimeEnforcementSnapshot modify(
            String runtime, String runtimeVersion, String repositoryScopeHash,
            String primaryRepositoryKey, List<String> writableRepositoryKeys,
            long timeoutSeconds, long outputLimitBytes) {
        return new RuntimeEnforcementSnapshot(
                SCHEMA_V1, runtime, runtimeVersion, repositoryScopeHash,
                primaryRepositoryKey, RunMode.MODIFY_WORKSPACE,
                writableRepositoryKeys, timeoutSeconds, outputLimitBytes, null);
    }

    /**
     * 按领域 RunMode 固化 Runtime 边界，并冻结最终 RuntimeSelection 的规范 Hash。
     */
    public static RuntimeEnforcementSnapshot forRun(
            String runtime, String runtimeVersion, String repositoryScopeHash,
            String primaryRepositoryKey, RunMode runMode,
            List<String> writableRepositoryKeys,
            long timeoutSeconds, long outputLimitBytes,
            String runtimeSelectionHash) {
        if (runMode == null) {
            throw new IllegalArgumentException("runtime run mode must not be null");
        }
        List<String> writable = runMode.modifiesWorkspace()
                ? writableRepositoryKeys : Collections.<String>emptyList();
        return new RuntimeEnforcementSnapshot(
                SCHEMA_V2, runtime, runtimeVersion, repositoryScopeHash,
                primaryRepositoryKey, runMode, writable,
                timeoutSeconds, outputLimitBytes, runtimeSelectionHash);
    }

    /**
     * 从持久化 JSON 恢复；无 schema 或 {@code @1} 视为旧形态，{@code @2} 必须带 Hash。
     */
    public static RuntimeEnforcementSnapshot restore(
            String schema, String runtime, String runtimeVersion,
            String repositoryScopeHash, String primaryRepositoryKey,
            RunMode runMode, List<String> writableRepositoryKeys,
            long timeoutSeconds, long outputLimitBytes,
            String runtimeSelectionHash) {
        String normalizedSchema = schema == null || schema.trim().isEmpty()
                ? SCHEMA_V1 : schema.trim();
        if (SCHEMA_V1.equals(normalizedSchema)) {
            if (runtimeSelectionHash != null && !runtimeSelectionHash.trim().isEmpty()) {
                throw new IllegalArgumentException(
                        "runtime-enforcement@1 must not carry runtimeSelectionHash");
            }
            if (runMode.modifiesWorkspace()) {
                return modify(
                        runtime, runtimeVersion, repositoryScopeHash,
                        primaryRepositoryKey, writableRepositoryKeys,
                        timeoutSeconds, outputLimitBytes);
            }
            return readOnly(
                    runtime, runtimeVersion, repositoryScopeHash,
                    primaryRepositoryKey, timeoutSeconds, outputLimitBytes);
        }
        if (SCHEMA_V2.equals(normalizedSchema)) {
            return new RuntimeEnforcementSnapshot(
                    SCHEMA_V2, runtime, runtimeVersion, repositoryScopeHash,
                    primaryRepositoryKey, runMode, writableRepositoryKeys,
                    timeoutSeconds, outputLimitBytes, runtimeSelectionHash);
        }
        throw new IllegalArgumentException(
                "unsupported runtime enforcement schema: " + normalizedSchema);
    }

    /**
     * 新版 enforcement 是否要求启动时加载并校验已持久化的 RuntimeSelection。
     */
    public boolean requiresPersistedRuntimeSelection() {
        return SCHEMA_V2.equals(schema);
    }

    /**
     * 要求调用方持有的选择 Hash 与冻结摘要一致。
     */
    public void requireRuntimeSelectionHash(String actualHash) {
        if (!requiresPersistedRuntimeSelection()) {
            throw new IllegalStateException(
                    "runtime enforcement does not freeze RuntimeSelection");
        }
        String expected = DomainText.requireSha256(
                actualHash, "actual runtime selection hash");
        if (!runtimeSelectionHash.equals(expected)) {
            throw new IllegalStateException(
                    "RuntimeSelection hash does not match runtime enforcement");
        }
    }

    /**
     * 要求执行时加载的不可变 Repository Scope 仍与冻结 Runtime 边界一致。
     */
    public void requireRepositoryScope(RepositoryScope repositoryScope) {
        if (repositoryScope == null
                || !repositoryScopeHash.equals(repositoryScope.getScopeHash())
                || !primaryRepositoryKey.equals(
                repositoryScope.getPrimaryRepositoryKey())) {
            throw new IllegalStateException(
                    "Runtime repository scope does not match persisted snapshot");
        }
        repositoryScope.requireRepositoryRoots(writableRepositoryKeys);
    }

    /**
     * 返回本轮冻结 Scope 的逻辑仓库及实际读写权限，不暴露绝对路径。
     */
    public List<RunRepositoryScopeFact> repositoryScopeFacts(
            RepositoryScope repositoryScope) {
        requireRepositoryScope(repositoryScope);
        Set<String> writable = new HashSet<String>(
                writableRepositoryKeys);
        List<RunRepositoryScopeFact> facts =
                new ArrayList<RunRepositoryScopeFact>();
        for (ResolvedRepository repository
                : repositoryScope.getRepositories()) {
            String repositoryKey = repository.getRepositoryKey();
            RunRepositoryScopeFact.Access access =
                    writable.contains(repositoryKey)
                            ? RunRepositoryScopeFact.Access.WRITE
                            : RunRepositoryScopeFact.Access.READ;
            facts.add(RunRepositoryScopeFact.of(
                    repositoryKey, repository.getRelativePath(),
                    primaryRepositoryKey.equals(repositoryKey), access));
        }
        return Collections.unmodifiableList(facts);
    }

    private static String normalizeSchema(String schema) {
        String normalized = DomainText.require(schema, "runtime enforcement schema", 64);
        if (!SCHEMA_V1.equals(normalized) && !SCHEMA_V2.equals(normalized)) {
            throw new IllegalArgumentException(
                    "unsupported runtime enforcement schema: " + normalized);
        }
        return normalized;
    }

    private static String normalizeSelectionHash(
            String schema, String runtimeSelectionHash) {
        if (SCHEMA_V1.equals(schema)) {
            if (runtimeSelectionHash != null
                    && !runtimeSelectionHash.trim().isEmpty()) {
                throw new IllegalArgumentException(
                        "runtime-enforcement@1 must not carry runtimeSelectionHash");
            }
            return null;
        }
        return DomainText.requireSha256(
                runtimeSelectionHash, "runtime selection hash");
    }

    private static List<String> normalizeRepositories(List<String> repositories) {
        if (repositories == null || repositories.contains(null)) {
            throw new IllegalArgumentException(
                    "runtime writable repositories must not contain null");
        }
        List<String> normalized = new ArrayList<String>();
        Set<String> unique = new HashSet<String>();
        for (String repository : repositories) {
            String key = DomainText.require(
                    repository, "runtime writable repository key", 512);
            if (!unique.add(key)) {
                throw new IllegalArgumentException(
                        "runtime writable repositories must not contain duplicates");
            }
            normalized.add(key);
        }
        Collections.sort(normalized);
        return Collections.unmodifiableList(normalized);
    }
}
