package com.example.agentweb.domain.workbench;

import com.example.agentweb.domain.shared.CanonicalHashing;

/**
 * RuntimeSelection 非秘密字段的规范指纹与 Hash；只接受原始字段，不依赖 app 层类型。
 *
 * @author alex
 * @since 2026-09-08
 */
public final class RuntimeSelectionCanonical {

    public static final String HASH_SCHEMA = "runtime-selection@1";

    private RuntimeSelectionCanonical() {
    }

    /**
     * 预检指纹：覆盖 profileId、agentType、endpoint、model、reasoningEffort、
     * runtimeEnvironment；缺省值按空串参与 framing。
     */
    public static String fingerprint(
            String profileId, String agentType, String endpoint, String model,
            String reasoningEffort, String runtimeEnvironment) {
        StringBuilder canonical = new StringBuilder();
        appendSelectionFields(
                canonical, profileId, agentType, endpoint, model,
                reasoningEffort, runtimeEnvironment);
        return CanonicalHashing.sha256(canonical.toString());
    }

    /**
     * 最终选择 Hash：{@code runtime-selection@1} 域标记 + 六个非秘密字段 + 版本策略。
     */
    public static String hash(
            String profileId, String agentType, String endpoint, String model,
            String reasoningEffort, String runtimeEnvironment,
            String versionPolicyMode, String exactVersion) {
        StringBuilder canonical = new StringBuilder();
        CanonicalHashing.appendFramed(canonical, "schema", HASH_SCHEMA);
        appendSelectionFields(
                canonical, profileId, agentType, endpoint, model,
                reasoningEffort, runtimeEnvironment);
        CanonicalHashing.appendFramed(
                canonical, "versionPolicyMode", versionPolicyMode);
        CanonicalHashing.appendFramed(canonical, "exactVersion", exactVersion);
        return CanonicalHashing.sha256(canonical.toString());
    }

    private static void appendSelectionFields(
            StringBuilder canonical, String profileId, String agentType,
            String endpoint, String model, String reasoningEffort,
            String runtimeEnvironment) {
        CanonicalHashing.appendFramed(canonical, "profileId", profileId);
        CanonicalHashing.appendFramed(canonical, "agentType", agentType);
        CanonicalHashing.appendFramed(canonical, "endpoint", endpoint);
        CanonicalHashing.appendFramed(canonical, "model", model);
        CanonicalHashing.appendFramed(
                canonical, "reasoningEffort", reasoningEffort);
        CanonicalHashing.appendFramed(
                canonical, "runtimeEnvironment", runtimeEnvironment);
    }
}
