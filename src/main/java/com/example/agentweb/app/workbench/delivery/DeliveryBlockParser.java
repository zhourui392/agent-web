package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从助手终态消息解析唯一 delivery JSON 块。
 *
 * @author alex
 * @since 2026-09-08
 */
public final class DeliveryBlockParser {

    private static final Pattern DELIVERY_BLOCK = Pattern.compile(
            "```delivery:([A-Za-z0-9._-]+)\\s*\\n([\\s\\S]*?)\\n```");

    private DeliveryBlockParser() {
    }

    public static ParsedDelivery parse(String assistantContent, String expectedContractId) {
        Objects.requireNonNull(expectedContractId, "expected contract id");
        if (assistantContent == null || assistantContent.isBlank()) {
            return ParsedDelivery.invalid("DELIVERY_BLOCK_MISSING");
        }
        Matcher matcher = DELIVERY_BLOCK.matcher(assistantContent);
        List<ParsedDelivery> matches = new ArrayList<ParsedDelivery>();
        while (matcher.find()) {
            String contractId = matcher.group(1).trim();
            String body = matcher.group(2).trim();
            matches.add(ParsedDelivery.valid(contractId, body));
        }
        if (matches.isEmpty()) {
            return ParsedDelivery.invalid("DELIVERY_BLOCK_MISSING");
        }
        if (matches.size() > 1) {
            return ParsedDelivery.invalid("DELIVERY_BLOCK_MULTIPLE");
        }
        ParsedDelivery single = matches.get(0);
        if (!expectedContractId.equals(single.contractId())) {
            return ParsedDelivery.invalid("DELIVERY_CONTRACT_MISMATCH");
        }
        if (single.canonicalJson() == null || single.canonicalJson().isBlank()) {
            return ParsedDelivery.invalid("DELIVERY_JSON_EMPTY");
        }
        return single;
    }

    public static boolean isRequirementsContract(String contractId) {
        return StageDeliveryContract.REQUIREMENTS_V1.equals(contractId);
    }

    public record ParsedDelivery(
            boolean valid, String contractId, String canonicalJson, String errorCode) {

        public static ParsedDelivery valid(String contractId, String canonicalJson) {
            return new ParsedDelivery(true, contractId, canonicalJson, null);
        }

        public static ParsedDelivery invalid(String errorCode) {
            return new ParsedDelivery(false, null, null, errorCode);
        }

        public List<String> asDiagnostic() {
            return errorCode == null
                    ? Collections.emptyList()
                    : Collections.singletonList(errorCode);
        }
    }
}
