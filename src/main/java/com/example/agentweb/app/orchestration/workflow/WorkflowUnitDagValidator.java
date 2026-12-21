package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.orchestration.WorkflowVerdictModels.TaskUnitInput;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.OrchestrationPlanStep;
import com.example.agentweb.domain.orchestration.TaskUnit;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates {@link TaskUnit} DAG acyclicity, assigns topological {@code stageIndex},
 * and rejects parallel write units with overlapping {@code fileScope} (R5, T13, T13-err).
 *
 * @author zhourui
 * @since 2026-12-20
 */
public final class WorkflowUnitDagValidator {

    private WorkflowUnitDagValidator() {
    }

    /**
     * Converts raw verdict unit inputs into validated {@link TaskUnit} objects with
     * topological {@code stageIndex} values and disjoint parallel write footprints.
     *
     * @param inputs raw units from {@code split-tasks}
     * @return validated ordered unit list
     * @throws IllegalArgumentException on empty list, duplicates, cycles, or overlapping parallel scopes
     */
    public static List<TaskUnit> validateAndStage(List<TaskUnitInput> inputs) {
        if (inputs == null || inputs.isEmpty()) {
            throw new IllegalArgumentException("split-tasks must produce at least 1 unit");
        }
        List<OrchestrationPlanStep> rawSteps = new ArrayList<>(inputs.size());
        for (TaskUnitInput in : inputs) {
            TaskUnit unit = TaskUnit.builder()
                    .unitId(in.unitId())
                    .title(in.title())
                    .description(in.description())
                    .roleMention(in.roleMention())
                    .dependsOn(in.dependsOn())
                    .repos(in.repos())
                    .fileScope(in.fileScope())
                    .deniedPaths(in.deniedPaths())
                    .verifyCommands(in.verifyCommands())
                    .stageIndex(1)
                    .build();
            rawSteps.add(unit.toPlanStep());
        }
        // Reuse OrchestrationPlan's existing Kahn validator for uniqueness, refs, and cycles
        OrchestrationPlan probe = OrchestrationPlan.createStateMachine(OrchestrationPlan.PlanState.builder()
                .id("dag-probe").ownerUserId("validator").title("probe")
                .steps(rawSteps).createdAt(java.time.Instant.EPOCH).build());
        List<TaskUnit> staged = probe.getSteps().stream().map(TaskUnit::fromPlanStep).toList();
        assertDisjointParallelWriteScopes(staged);
        return staged;
    }

    private static void assertDisjointParallelWriteScopes(List<TaskUnit> units) {
        Map<String, Set<String>> ancestors = computeAncestors(units);
        for (int i = 0; i < units.size(); i++) {
            TaskUnit a = units.get(i);
            for (int j = i + 1; j < units.size(); j++) {
                TaskUnit b = units.get(j);
                if (areOrdered(a.getUnitId(), b.getUnitId(), ancestors)
                        || !reposOverlap(a.getRepos(), b.getRepos())) {
                    continue;
                }
                String overlap = findOverlap(a.getFileScope(), b.getFileScope());
                if (overlap != null) {
                    throw new IllegalArgumentException(
                            "Parallel units '" + a.getUnitId() + "' and '" + b.getUnitId()
                                    + "' have overlapping fileScope: " + overlap);
                }
            }
        }
    }

    private static Map<String, Set<String>> computeAncestors(List<TaskUnit> units) {
        Map<String, List<String>> depsById = new HashMap<>();
        for (TaskUnit u : units) {
            depsById.put(u.getUnitId(), u.getDependsOn());
        }
        Map<String, Set<String>> ancestors = new HashMap<>();
        for (TaskUnit u : units) {
            Set<String> visited = new HashSet<>();
            Deque<String> stack = new ArrayDeque<>(u.getDependsOn());
            while (!stack.isEmpty()) {
                String dep = stack.pop();
                if (visited.add(dep)) {
                    stack.addAll(depsById.getOrDefault(dep, List.of()));
                }
            }
            ancestors.put(u.getUnitId(), visited);
        }
        return ancestors;
    }

    private static boolean areOrdered(String idA, String idB, Map<String, Set<String>> ancestors) {
        return ancestors.getOrDefault(idA, Set.of()).contains(idB)
                || ancestors.getOrDefault(idB, Set.of()).contains(idA);
    }

    private static boolean reposOverlap(List<String> reposA, List<String> reposB) {
        if (reposA.isEmpty() || reposB.isEmpty()) {
            return true;
        }
        Set<String> setA = new HashSet<>(reposA);
        for (String repo : reposB) {
            if (setA.contains(repo)) {
                return true;
            }
        }
        return false;
    }

    private static String findOverlap(List<String> scopeA, List<String> scopeB) {
        for (String rawA : scopeA) {
            String a = normalizeScope(rawA);
            for (String rawB : scopeB) {
                String b = normalizeScope(rawB);
                if (scopesOverlap(a, b)) {
                    return rawA + " <-> " + rawB;
                }
            }
        }
        return null;
    }

    private static boolean scopesOverlap(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        return a.startsWith(b + "/") || b.startsWith(a + "/");
    }

    private static String normalizeScope(String raw) {
        String s = raw == null ? "" : raw.trim().replace('\\', '/');
        if (s.startsWith("./")) {
            s = s.substring(2);
        }
        int wildcardIdx = s.indexOf('*');
        if (wildcardIdx >= 0) {
            s = s.substring(0, wildcardIdx);
        }
        while (s.endsWith("/") && s.length() > 1) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
