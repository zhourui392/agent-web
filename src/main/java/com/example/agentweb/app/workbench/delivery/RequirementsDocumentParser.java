package com.example.agentweb.app.workbench.delivery;

import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.delivery.RequirementReadinessPolicy;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 将托管需求 JSON 解析为 {@link RequirementReadinessPolicy.RequirementsDocument}。
 *
 * @author alex
 * @since 2026-09-08
 */
public final class RequirementsDocumentParser {

    private final ObjectMapper objectMapper;

    public RequirementsDocumentParser(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @SuppressWarnings("unchecked")
    public RequirementReadinessPolicy.RequirementsDocument parse(String canonicalJson) {
        try {
            Map<String, Object> root = objectMapper.readValue(
                    canonicalJson, new TypeReference<Map<String, Object>>() {
                    });
            Map<String, Object> body = root.containsKey("body")
                    ? (Map<String, Object>) root.get("body")
                    : root;
            Map<String, Object> scope = body.get("scope") instanceof Map
                    ? (Map<String, Object>) body.get("scope")
                    : Collections.emptyMap();
            List<String> included = asStringList(scope.get("included"));
            List<String> excluded = asStringList(scope.get("excluded"));
            List<RequirementReadinessPolicy.RequirementItem> requirements =
                    asRequirementItems(body.get("requirements"));
            List<RequirementReadinessPolicy.ScenarioItem> scenarios =
                    asScenarioItems(body.get("scenarios"));
            List<Map<String, Object>> constraints =
                    body.get("constraints") instanceof List
                            ? (List<Map<String, Object>>) body.get("constraints")
                            : Collections.emptyList();
            List<RequirementReadinessPolicy.OpenQuestionItem> questions =
                    asOpenQuestions(body.get("openQuestions"));
            return new RequirementReadinessPolicy.RequirementsDocument(
                    asString(body.get("goal")), included, excluded,
                    requirements, scenarios, constraints, questions);
        } catch (WorkbenchDomainException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new WorkbenchDomainException(
                    WorkbenchErrorCode.DELIVERY_CONTRACT_INVALID,
                    "requirements JSON is invalid");
        }
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static List<String> asStringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<String>();
        for (Object item : list) {
            result.add(String.valueOf(item));
        }
        return result;
    }

    private static List<RequirementReadinessPolicy.RequirementItem>
            asRequirementItems(Object value) {
        if (!(value instanceof List<?> list)) {
            return Collections.emptyList();
        }
        List<RequirementReadinessPolicy.RequirementItem> result =
                new ArrayList<RequirementReadinessPolicy.RequirementItem>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            result.add(new RequirementReadinessPolicy.RequirementItem(
                    asString(map.get("id")),
                    asString(map.get("description")),
                    asString(map.get("decisionStatus"))));
        }
        return result;
    }

    private static List<RequirementReadinessPolicy.ScenarioItem>
            asScenarioItems(Object value) {
        if (!(value instanceof List<?> list)) {
            return Collections.emptyList();
        }
        List<RequirementReadinessPolicy.ScenarioItem> result =
                new ArrayList<RequirementReadinessPolicy.ScenarioItem>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            result.add(new RequirementReadinessPolicy.ScenarioItem(
                    asString(map.get("id")),
                    asStringList(map.get("requirementIds")),
                    asString(map.get("given")),
                    asString(map.get("when")),
                    asString(map.get("then"))));
        }
        return result;
    }

    private static List<RequirementReadinessPolicy.OpenQuestionItem>
            asOpenQuestions(Object value) {
        if (!(value instanceof List<?> list)) {
            return Collections.emptyList();
        }
        List<RequirementReadinessPolicy.OpenQuestionItem> result =
                new ArrayList<RequirementReadinessPolicy.OpenQuestionItem>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            boolean blocking = Boolean.TRUE.equals(map.get("blocking"))
                    || "true".equalsIgnoreCase(asString(map.get("blocking")));
            result.add(new RequirementReadinessPolicy.OpenQuestionItem(
                    asString(map.get("id")),
                    asString(map.get("question")),
                    asString(map.get("category")),
                    blocking,
                    asString(map.get("status")),
                    asString(map.get("resolution"))));
        }
        return result;
    }
}
