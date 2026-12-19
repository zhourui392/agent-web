package com.example.agentweb.infra.runtime;

import com.example.agentweb.app.runtime.port.SubAgentBinding;
import com.example.agentweb.domain.subagent.SubAgentHookDefinition;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 将已发布的 command hooks 物化到单次 CODEX_HOME。
 *
 * @author alex
 * @since 2026-11-07
 */
public final class RuntimeHookMaterializer {

    private static final Pattern SAFE_IDENTIFIER =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,119}");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public void materialize(SubAgentBinding binding, Path codexHome) {
        if (binding == null || binding.getHooks().isEmpty()) {
            return;
        }
        Objects.requireNonNull(codexHome, "codexHome");
        try {
            Files.createDirectories(codexHome);
            Files.setPosixFilePermissions(codexHome,
                    PosixFilePermissions.fromString("rwx------"));
            Path hookDirectory = codexHome.resolve("sub-agent-hooks");
            Files.createDirectory(hookDirectory);
            Files.setPosixFilePermissions(hookDirectory,
                    PosixFilePermissions.fromString("rwx------"));
            Map<String, List<HookGroup>> hooksByEvent = new LinkedHashMap<String, List<HookGroup>>();
            for (SubAgentHookDefinition hook : binding.getHooks()) {
                String identifier = safeIdentifier(hook.getIdentifier());
                Path script = hookDirectory.resolve(identifier + ".sh");
                Files.writeString(script, hook.getScript(), StandardCharsets.UTF_8);
                Files.setPosixFilePermissions(script,
                        PosixFilePermissions.fromString("rw-------"));
                HookHandler handler = new HookHandler(
                        script.toAbsolutePath().toString(), hook.getTimeoutSeconds());
                HookGroup group = new HookGroup(hook.getMatcher(), List.of(handler));
                hooksByEvent.computeIfAbsent(hook.getEvent(), ignored -> new ArrayList<HookGroup>())
                        .add(group);
            }
            Map<String, Object> document = new LinkedHashMap<String, Object>();
            document.put("description", "Managed sub-agent hooks");
            document.put("hooks", hooksByEvent);
            Path hooksFile = codexHome.resolve("hooks.json");
            Files.writeString(hooksFile, MAPPER.writeValueAsString(document),
                    StandardCharsets.UTF_8);
            Files.setPosixFilePermissions(hooksFile,
                    PosixFilePermissions.fromString("rw-------"));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("sub-agent hooks could not be serialized", failure);
        } catch (IOException failure) {
            throw new IllegalStateException("sub-agent hooks could not be materialized", failure);
        }
    }

    private String safeIdentifier(String value) {
        if (value == null || !SAFE_IDENTIFIER.matcher(value).matches()) {
            throw new IllegalStateException("sub-agent hook identifier is unsafe");
        }
        return value;
    }

    private record HookGroup(String matcher, List<HookHandler> hooks) {
    }

    private record HookHandler(String type, String command, int timeout) {
        private HookHandler(String script, int timeout) {
            this("command", "/bin/sh " + shellQuote(script), timeout);
        }

        private static String shellQuote(String value) {
            return "'" + value.replace("'", "'\\''") + "'";
        }
    }
}
