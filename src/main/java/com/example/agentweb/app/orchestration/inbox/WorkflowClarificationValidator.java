package com.example.agentweb.app.orchestration.inbox;

import com.example.agentweb.app.orchestration.inbox.WorkflowInboxModels.ClarificationAnswer;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Validates required clarification answers and merges them back into {@code clarification_json}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
final class WorkflowClarificationValidator {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private WorkflowClarificationValidator() {
    }

    static String validateAndMerge(String existingJson, List<ClarificationAnswer> answers, Instant answeredAt) {
        if (answers == null || answers.isEmpty()) {
            throw new IllegalArgumentException("answers must not be empty");
        }
        Map<String, Object> doc = readJsonObject(existingJson);
        Map<String, ClarificationAnswer> byId = new LinkedHashMap<>();
        for (ClarificationAnswer answer : answers) {
            if (answer != null && answer.questionId() != null && !answer.questionId().isBlank()) {
                byId.put(answer.questionId().trim(), answer);
            }
        }
        verifyRequiredAnswered(doc, byId);
        doc.put("answers", answers);
        doc.put("answeredAt", answeredAt.toEpochMilli());
        try {
            return MAPPER.writeValueAsString(doc);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to serialize clarification answers", ex);
        }
    }

    private static void verifyRequiredAnswered(Map<String, Object> doc, Map<String, ClarificationAnswer> byId) {
        Object rawQuestions = doc.get("questions");
        if (!(rawQuestions instanceof List<?> questions)) {
            return;
        }
        for (Object item : questions) {
            if (!(item instanceof Map<?, ?> q)) {
                continue;
            }
            boolean required = !Boolean.FALSE.equals(q.get("required"));
            String qId = resolveQuestionId(q);
            if (!required || qId == null) {
                continue;
            }
            ClarificationAnswer ans = byId.get(qId);
            boolean hasValue = ans != null
                    && (hasText(ans.selectedOption()) || hasText(ans.freeText()));
            if (!hasValue) {
                throw new IllegalArgumentException("Missing answer for required question: " + qId);
            }
        }
    }

    private static String resolveQuestionId(Map<?, ?> question) {
        Object rawId = question.get("id");
        if (rawId == null) {
            rawId = question.get("questionId");
        }
        if (rawId == null) {
            return null;
        }
        String trimmed = String.valueOf(rawId).trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Map<String, Object> readJsonObject(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> map = MAPPER.readValue(json, MAP_TYPE);
            return map == null ? new LinkedHashMap<>() : new LinkedHashMap<>(map);
        } catch (IOException ex) {
            return new LinkedHashMap<>();
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
