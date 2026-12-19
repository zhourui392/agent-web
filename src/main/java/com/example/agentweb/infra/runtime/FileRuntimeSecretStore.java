package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.subagent.SubAgentSecretWriter;
import org.springframework.core.env.Environment;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Objects;
import java.util.Set;
import java.util.Properties;
import java.util.UUID;

/**
 * 从进程环境或 Git 忽略的 secrets.properties 解析 Secret，并支持追加子 agent Key 版本。
 *
 * @author alex
 * @since 2026-11-07
 */
public final class FileRuntimeSecretStore
        implements RuntimeSecretResolver, SubAgentSecretWriter {

    public static final String SUB_AGENT_REFERENCE_PREFIX = "sub-agent-secret:";
    private static final String ENVIRONMENT_REFERENCE_PREFIX = "environment:";
    private static final String PROPERTY_PREFIX = "AGENT_SUB_AGENT_SECRET_";

    private final Environment environment;
    private final Path secretsFile;

    public FileRuntimeSecretStore(Environment environment, Path secretsFile) {
        this.environment = Objects.requireNonNull(environment, "environment");
        this.secretsFile = Objects.requireNonNull(secretsFile, "secretsFile")
                .toAbsolutePath().normalize();
    }

    @Override
    public char[] resolve(String reference) {
        String normalized = requireReference(reference);
        String value;
        if (normalized.startsWith(SUB_AGENT_REFERENCE_PREFIX)) {
            String property = normalized.substring(SUB_AGENT_REFERENCE_PREFIX.length()).trim();
            value = load().getProperty(property);
            if (value == null) {
                value = environment.getProperty(property);
            }
        } else if (normalized.startsWith(ENVIRONMENT_REFERENCE_PREFIX)) {
            String property = normalized.substring(
                    ENVIRONMENT_REFERENCE_PREFIX.length()).trim();
            value = environment.getProperty(property);
            if (value == null) {
                value = System.getenv(property);
            }
        } else {
            value = environment.getProperty(normalized);
            if (value == null) {
                value = System.getenv(normalized);
            }
        }
        if (value == null || value.isEmpty()) {
            throw new IllegalStateException("required runtime Secret reference is unavailable");
        }
        return value.toCharArray();
    }

    @Override
    public String write(String apiKey) {
        if (apiKey == null || apiKey.length() < 8 || apiKey.length() > 4096
                || apiKey.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("sub-agent API Key is invalid");
        }
        String property = PROPERTY_PREFIX + UUID.randomUUID().toString().replace("-", "")
                .toUpperCase(java.util.Locale.ROOT);
        writeProperty(property, apiKey);
        return SUB_AGENT_REFERENCE_PREFIX + property;
    }

    private void writeProperty(String property, String value) {
        try {
            Path parent = secretsFile.getParent();
            if (parent == null) {
                throw new IllegalArgumentException("secret file requires a parent directory");
            }
            Files.createDirectories(parent);
            Files.setPosixFilePermissions(parent,
                    PosixFilePermissions.fromString("rwx------"));
            Path lockFile = parent.resolve(secretsFile.getFileName() + ".lock");
            try (FileChannel channel = FileChannel.open(lockFile,
                    Set.of(StandardOpenOption.CREATE, StandardOpenOption.WRITE),
                    PosixFilePermissions.asFileAttribute(
                            PosixFilePermissions.fromString("rw-------")));
                 FileLock ignored = channel.lock()) {
                Files.setPosixFilePermissions(lockFile,
                        PosixFilePermissions.fromString("rw-------"));
                Properties properties = load();
                properties.setProperty(property, value);
                Path temporary = parent.resolve(secretsFile.getFileName() + ".tmp-"
                        + UUID.randomUUID());
                boolean moved = false;
                try {
                    Files.createFile(temporary, PosixFilePermissions.asFileAttribute(
                            PosixFilePermissions.fromString("rw-------")));
                    try (Writer writer = Files.newBufferedWriter(temporary,
                            StandardCharsets.UTF_8, StandardOpenOption.WRITE)) {
                        properties.store(writer, "agent-web runtime secrets");
                        writer.flush();
                    }
                    try (FileChannel temporaryChannel = FileChannel.open(temporary,
                            StandardOpenOption.WRITE)) {
                        temporaryChannel.force(true);
                    }
                    moveAtomically(temporary, secretsFile);
                    moved = true;
                    Files.setPosixFilePermissions(secretsFile,
                            PosixFilePermissions.fromString("rw-------"));
                } finally {
                    if (!moved) {
                        Files.deleteIfExists(temporary);
                    }
                }
            }
        } catch (IOException failure) {
            throw new IllegalStateException("sub-agent API Key could not be stored", failure);
        }
    }

    private Properties load() {
        Properties properties = new Properties();
        if (!Files.isRegularFile(secretsFile)) {
            return properties;
        }
        try (Reader reader = Files.newBufferedReader(secretsFile, StandardCharsets.UTF_8)) {
            properties.load(reader);
            return properties;
        } catch (IOException failure) {
            throw new IllegalStateException("runtime Secret file could not be read", failure);
        }
    }

    private void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException failure) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private String requireReference(String reference) {
        if (reference == null || reference.trim().isEmpty() || reference.length() > 300) {
            throw new IllegalArgumentException("runtime Secret reference is invalid");
        }
        String normalized = reference.trim();
        if (normalized.startsWith(SUB_AGENT_REFERENCE_PREFIX)) {
            return normalized;
        }
        if (normalized.startsWith(ENVIRONMENT_REFERENCE_PREFIX)) {
            String variable = normalized.substring(
                    ENVIRONMENT_REFERENCE_PREFIX.length()).trim();
            if (!variable.matches("[A-Za-z_][A-Za-z0-9_]{0,159}")) {
                throw new IllegalArgumentException("runtime Secret reference is invalid");
            }
            return normalized;
        }
        if (!normalized.matches("[A-Za-z_][A-Za-z0-9_.-]{0,255}")) {
            throw new IllegalArgumentException("runtime Secret reference is invalid");
        }
        return normalized;
    }
}
