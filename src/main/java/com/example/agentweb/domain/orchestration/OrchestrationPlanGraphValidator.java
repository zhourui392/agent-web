package com.example.agentweb.domain.orchestration;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Validates step uniqueness, dependency references, and acyclicity, and assigns
 * 1-based topological stage indices via Kahn's algorithm.
 *
 * @author zhourui
 * @since 2026-12-20
 */
final class OrchestrationPlanGraphValidator {

    private OrchestrationPlanGraphValidator() {
    }

    static List<OrchestrationPlanStep> validateAndAssignStages(
            List<OrchestrationPlanStep> rawSteps, int maxSteps) {
        if (rawSteps == null || rawSteps.isEmpty()) {
            throw new IllegalArgumentException("Plan must contain at least 1 step");
        }
        if (rawSteps.size() > maxSteps) {
            throw new IllegalArgumentException("Plan exceeds max step limit: " + maxSteps);
        }
        Map<String, OrchestrationPlanStep> byId = indexUniqueSteps(rawSteps);
        Map<String, Integer> stages = computeTopologicalStages(byId);
        List<OrchestrationPlanStep> result = new ArrayList<>(rawSteps.size());
        for (OrchestrationPlanStep step : rawSteps) {
            result.add(step.withStageIndex(stages.get(step.getStepId())));
        }
        return Collections.unmodifiableList(result);
    }

    private static Map<String, OrchestrationPlanStep> indexUniqueSteps(
            List<OrchestrationPlanStep> rawSteps) {
        Map<String, OrchestrationPlanStep> byId = new LinkedHashMap<>();
        for (OrchestrationPlanStep step : rawSteps) {
            Objects.requireNonNull(step, "step");
            if (byId.put(step.getStepId(), step) != null) {
                throw new IllegalArgumentException("Duplicate stepId: " + step.getStepId());
            }
        }
        return byId;
    }

    private static Map<String, Integer> computeTopologicalStages(
            Map<String, OrchestrationPlanStep> byId) {
        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, List<String>> dependents = new HashMap<>();
        for (OrchestrationPlanStep step : byId.values()) {
            inDegree.put(step.getStepId(), step.getDependsOn().size());
            validateStepDependencies(step, byId, dependents);
        }
        return runKahnStages(byId.keySet(), inDegree, dependents);
    }

    private static void validateStepDependencies(OrchestrationPlanStep step,
                                                 Map<String, OrchestrationPlanStep> byId,
                                                 Map<String, List<String>> dependents) {
        for (String dep : step.getDependsOn()) {
            if (dep.equals(step.getStepId())) {
                throw new IllegalArgumentException("Step cannot depend on itself: " + dep);
            }
            if (!byId.containsKey(dep)) {
                throw new IllegalArgumentException(
                        "Step '" + step.getStepId() + "' depends on unknown step '" + dep + "'");
            }
            dependents.computeIfAbsent(dep, ignored -> new ArrayList<>()).add(step.getStepId());
        }
    }

    private static Map<String, Integer> runKahnStages(Iterable<String> stepIds,
                                                      Map<String, Integer> inDegree,
                                                      Map<String, List<String>> dependents) {
        Deque<String> queue = new ArrayDeque<>();
        Map<String, Integer> stages = new HashMap<>();
        int total = 0;
        for (String id : stepIds) {
            total++;
            if (inDegree.get(id) == 0) {
                queue.add(id);
                stages.put(id, 1);
            }
        }
        int visited = 0;
        while (!queue.isEmpty()) {
            String current = queue.poll();
            visited++;
            int nextStage = stages.get(current) + 1;
            for (String child : dependents.getOrDefault(current, Collections.emptyList())) {
                stages.merge(child, nextStage, Math::max);
                if (inDegree.merge(child, -1, Integer::sum) == 0) {
                    queue.add(child);
                }
            }
        }
        if (visited != total) {
            throw new IllegalArgumentException("Plan dependency graph contains a cycle");
        }
        return stages;
    }
}
