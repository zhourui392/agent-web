package com.example.agentweb.app.orchestration;

import com.example.agentweb.domain.orchestration.StageArtifact;
import com.example.agentweb.domain.shared.CanonicalHashing;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Safely persists and reads validated stage artifacts under
 * {@code <artifactsRoot>/<planId>/artifacts/} with path-traversal and symlink guards.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowArtifactStore {

    private static final Pattern PLAN_ID_PATTERN = Pattern.compile("[a-zA-Z0-9._-]{1,128}");
    private final Path baseRoot;

    /**
     * Creates an artifact store rooted at {@code baseRoot}.
     *
     * @param baseRoot base directory (defaults to {@code data/orchestration/plans})
     */
    public WorkflowArtifactStore(
            @Value("${agent.orchestration.artifacts-root:data/orchestration/plans}") String baseRoot) {
        this.baseRoot = Path.of(baseRoot).toAbsolutePath().normalize();
    }

    /**
     * Atomically writes artifact UTF-8 content and returns a hashed {@link StageArtifact}.
     *
     * @param request write specification
     * @return immutable artifact descriptor containing SHA-256 digest
     */
    public StageArtifact saveArtifact(ArtifactWriteRequest request) {
        Objects.requireNonNull(request, "request");
        Path artifactDir = resolvePlanArtifactsDir(request.planId());
        Path target = resolveSafeTarget(artifactDir, request.relativePath());
        String content = request.content() == null ? "" : request.content();
        try {
            Files.createDirectories(target.getParent());
            Path realDir = artifactDir.toRealPath();
            if (!target.getParent().toRealPath().startsWith(realDir)) {
                throw new SecurityException("Artifact path escapes plan directory via symlink");
            }
            Path tmp = Files.createTempFile(target.getParent(), ".artifact-", ".tmp");
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to persist workflow artifact: " + request.relativePath(), ex);
        }
        String normalizedRel = artifactDir.relativize(target).toString().replace('\\', '/');
        String sha256 = CanonicalHashing.sha256(content);
        Instant ts = request.createdAt() == null ? Instant.now() : request.createdAt();
        return new StageArtifact(request.stagePhase(), request.artifactType(),
                normalizedRel, sha256, request.summary(), ts);
    }

    /**
     * Reads UTF-8 text of a previously stored artifact with strict boundary checks.
     *
     * @param planId       owning plan ID
     * @param relativePath artifact path relative to {@code artifacts/}
     * @return file contents
     */
    public String readArtifactText(String planId, String relativePath) {
        Path artifactDir = resolvePlanArtifactsDir(planId);
        Path target = resolveSafeTarget(artifactDir, relativePath);
        try {
            Path realDir = artifactDir.toRealPath();
            Path realTarget = target.toRealPath();
            if (!realTarget.startsWith(realDir) || !Files.isRegularFile(realTarget)) {
                throw new SecurityException("Artifact path escapes plan directory or is not a file");
            }
            return Files.readString(realTarget, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read workflow artifact: " + relativePath, ex);
        }
    }

    private Path resolvePlanArtifactsDir(String planId) {
        if (planId == null || !PLAN_ID_PATTERN.matcher(planId.trim()).matches()) {
            throw new IllegalArgumentException("Invalid planId for artifact storage");
        }
        Path dir = baseRoot.resolve(planId.trim()).resolve("artifacts").normalize();
        if (!dir.startsWith(baseRoot)) {
            throw new SecurityException("planId escapes artifacts root");
        }
        return dir;
    }

    private Path resolveSafeTarget(Path artifactDir, String relativePath) {
        if (relativePath == null || relativePath.isBlank() || relativePath.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Artifact relativePath must be non-blank and valid");
        }
        Path rel = Path.of(relativePath.trim());
        if (rel.isAbsolute()) {
            throw new SecurityException("Artifact relativePath must not be absolute");
        }
        Path target = artifactDir.resolve(rel).normalize();
        if (!target.startsWith(artifactDir) || target.equals(artifactDir)) {
            throw new SecurityException("Artifact relativePath escapes plan directory: " + relativePath);
        }
        return target;
    }

    /**
     * Write specification for {@link #saveArtifact(ArtifactWriteRequest)}.
     *
     * @param planId       owning plan ID
     * @param stagePhase   stage phase name
     * @param artifactType logical artifact type
     * @param relativePath path relative to {@code artifacts/}
     * @param content      UTF-8 artifact content
     * @param summary      concise human-readable summary
     * @param createdAt    creation timestamp
     * @since 2026-12-20
     */
    public record ArtifactWriteRequest(
            String planId,
            String stagePhase,
            String artifactType,
            String relativePath,
            String content,
            String summary,
            Instant createdAt) {
    }
}
