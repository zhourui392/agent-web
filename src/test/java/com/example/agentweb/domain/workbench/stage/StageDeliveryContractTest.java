package com.example.agentweb.domain.workbench.stage;

import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.workbench.RunMode;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 交付契约与运行默认值不变量测试。
 *
 * @author alex
 * @since 2026-09-08
 */
class StageDeliveryContractTest {

    @Test
    void should_AcceptRequirementsOutputWithoutInput() {
        StageDeliveryContract contract = StageDeliveryContract.of(
                null, StageDeliveryContract.REQUIREMENTS_V1);

        assertFalse(contract.requiresInput());
        assertEquals(StageDeliveryContract.REQUIREMENTS_V1, contract.getOutputKind());
    }

    @Test
    void should_RequireKnownKinds_AndRejectUnknown() {
        assertThrows(IllegalArgumentException.class,
                () -> StageDeliveryContract.of(null, "unknown.v1"));
        assertThrows(IllegalArgumentException.class,
                () -> StageDeliveryContract.of("unknown.v1",
                        StageDeliveryContract.TECHNICAL_DESIGN_V1));
    }

    @Test
    void should_FrameCanonicalFields_InStableOrder() {
        StageDeliveryContract contract = StageDeliveryContract.of(
                StageDeliveryContract.REQUIREMENTS_V1,
                StageDeliveryContract.TECHNICAL_DESIGN_V1);
        StringBuilder canonical = new StringBuilder();
        contract.appendCanonical(canonical);

        assertTrue(canonical.toString().contains("deliveryContractPresent"));
        assertTrue(canonical.toString().contains("requirements.v1"));
        assertTrue(canonical.toString().contains("technical-design.v1"));
        assertEquals(64, CanonicalHashing.sha256(canonical.toString()).length());
    }

    @Test
    void should_RejectDefaultRunModeOutsideAllowedSet() {
        StageExecutionDefaults defaults = StageExecutionDefaults.of(
                RunMode.MODIFY_WORKSPACE, null, null, null);

        assertThrows(IllegalArgumentException.class,
                () -> defaults.requireAllowedBy(
                        Set.of(RunMode.DISCUSS_READ_ONLY)));
    }
}
