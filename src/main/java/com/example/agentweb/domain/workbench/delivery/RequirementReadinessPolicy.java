package com.example.agentweb.domain.workbench.delivery;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 需求契约结构与阻塞业务问题的推进规则；不访问数据库。
 *
 * @author alex
 * @since 2026-09-08
 */
public final class RequirementReadinessPolicy {

    private RequirementReadinessPolicy() {
    }

    public static ReadinessResult evaluate(RequirementsDocument document) {
        Objects.requireNonNull(document, "requirements document");
        List<String> missing = new ArrayList<String>();
        if (document.goal() == null || document.goal().isBlank()) {
            missing.add("goal");
        }
        if (document.includedScope().isEmpty()) {
            missing.add("scope.included");
        }
        if (document.requirements().isEmpty()) {
            missing.add("requirements");
        }
        if (document.scenarios().isEmpty()) {
            missing.add("scenarios");
        }
        Set<String> requirementIds = new HashSet<String>();
        for (RequirementItem item : document.requirements()) {
            if (item.id() == null || item.id().isBlank()
                    || !requirementIds.add(item.id())) {
                missing.add("requirements.id");
                break;
            }
        }
        for (ScenarioItem scenario : document.scenarios()) {
            if (scenario.requirementIds().isEmpty()) {
                missing.add("scenarios.requirementIds");
                break;
            }
            for (String requirementId : scenario.requirementIds()) {
                if (!requirementIds.contains(requirementId)) {
                    missing.add("scenarios.requirementIds");
                    break;
                }
            }
        }
        List<String> blockingQuestions = new ArrayList<String>();
        for (OpenQuestionItem question : document.openQuestions()) {
            if (question.blocking()
                    && "BUSINESS".equals(question.category())
                    && "OPEN".equals(question.status())) {
                blockingQuestions.add(question.id());
            }
        }
        boolean ready = missing.isEmpty() && blockingQuestions.isEmpty();
        return new ReadinessResult(
                ready,
                Collections.unmodifiableList(missing),
                Collections.unmodifiableList(blockingQuestions));
    }

    public record ReadinessResult(
            boolean ready,
            List<String> missingFields,
            List<String> blockingBusinessQuestionIds) {
    }

    public record RequirementsDocument(
            String goal,
            List<String> includedScope,
            List<String> excludedScope,
            List<RequirementItem> requirements,
            List<ScenarioItem> scenarios,
            List<Map<String, Object>> constraints,
            List<OpenQuestionItem> openQuestions) {
    }

    public record RequirementItem(
            String id, String description, String decisionStatus) {
    }

    public record ScenarioItem(
            String id, List<String> requirementIds,
            String given, String when, String then) {
    }

    public record OpenQuestionItem(
            String id, String question, String category,
            boolean blocking, String status, String resolution) {
    }
}
