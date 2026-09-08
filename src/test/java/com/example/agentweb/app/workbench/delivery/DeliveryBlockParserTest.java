package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T4：交付块解析有效／缺块／多块。
 *
 * @author alex
 * @since 2026-09-08
 */
class DeliveryBlockParserTest {

    private static final String CONTRACT =
            StageDeliveryContract.REQUIREMENTS_V1;

    @Test
    void should_ParseSingleValidBlock() {
        String content = "前言\n```delivery:requirements.v1\n"
                + "{\"goal\":\"g\"}\n```\n尾";

        DeliveryBlockParser.ParsedDelivery parsed =
                DeliveryBlockParser.parse(content, CONTRACT);

        assertTrue(parsed.valid());
        assertEquals(CONTRACT, parsed.contractId());
        assertEquals("{\"goal\":\"g\"}", parsed.canonicalJson());
    }

    @Test
    void should_Reject_When_BlockMissing() {
        DeliveryBlockParser.ParsedDelivery parsed =
                DeliveryBlockParser.parse("no delivery here", CONTRACT);

        assertFalse(parsed.valid());
        assertEquals("DELIVERY_BLOCK_MISSING", parsed.errorCode());
    }

    @Test
    void should_Reject_When_MultipleBlocks() {
        String content = "```delivery:requirements.v1\n{}\n```\n"
                + "```delivery:requirements.v1\n{\"a\":1}\n```";

        DeliveryBlockParser.ParsedDelivery parsed =
                DeliveryBlockParser.parse(content, CONTRACT);

        assertFalse(parsed.valid());
        assertEquals("DELIVERY_BLOCK_MULTIPLE", parsed.errorCode());
    }
}
