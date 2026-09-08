package com.example.agentweb.domain.workbench.stage;

import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.shared.DomainText;
import lombok.EqualsAndHashCode;
import lombok.Getter;

/**
 * Stage 可选交付契约；空表示旧自由阶段。
 *
 * @author alex
 * @since 2026-09-08
 */
@Getter
@EqualsAndHashCode
public final class StageDeliveryContract {

    public static final String REQUIREMENTS_V1 = "requirements.v1";
    public static final String TECHNICAL_DESIGN_V1 = "technical-design.v1";

    private final String inputKind;
    private final String outputKind;

    private StageDeliveryContract(String inputKind, String outputKind) {
        this.inputKind = optionalKind(inputKind, "Stage delivery input kind");
        this.outputKind = DomainText.require(
                outputKind, "Stage delivery output kind", 64);
        requireKnownKind(this.outputKind, "Stage delivery output kind");
        if (this.inputKind != null) {
            requireKnownKind(this.inputKind, "Stage delivery input kind");
        }
    }

    public static StageDeliveryContract of(String inputKind, String outputKind) {
        return new StageDeliveryContract(inputKind, outputKind);
    }

    public boolean requiresInput() {
        return inputKind != null;
    }

    public void appendCanonical(StringBuilder canonical) {
        CanonicalHashing.appendFramed(
                canonical, "deliveryContractPresent", true);
        CanonicalHashing.appendFramed(
                canonical, "inputKind", inputKind == null ? "" : inputKind);
        CanonicalHashing.appendFramed(canonical, "outputKind", outputKind);
    }

    public static void appendCanonicalOrAbsent(
            StringBuilder canonical, StageDeliveryContract contract) {
        if (contract == null) {
            CanonicalHashing.appendFramed(
                    canonical, "deliveryContractPresent", false);
            return;
        }
        contract.appendCanonical(canonical);
    }

    private static String optionalKind(String value, String name) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return DomainText.require(value, name, 64);
    }

    private static void requireKnownKind(String kind, String name) {
        if (!REQUIREMENTS_V1.equals(kind) && !TECHNICAL_DESIGN_V1.equals(kind)) {
            throw new IllegalArgumentException(name + " is unsupported: " + kind);
        }
    }
}
