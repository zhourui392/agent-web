package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.orchestration.WorkflowVerdictModels.TaskUnitInput;
import com.example.agentweb.domain.orchestration.TaskUnit;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@link WorkflowUnitDagValidator} topological staging, cycle rejection,
 * and disjoint parallel write {@code fileScope} enforcement (T13, T13-err).
 *
 * @author zhourui
 * @since 2026-12-20
 */
class WorkflowUnitDagValidatorTest {

    @Test
    void assignsStagesForValidDagWithDisjointParallelScopes() {
        List<TaskUnitInput> inputs = List.of(
                unit("u-a", List.of(), List.of("src/module-a/")),
                unit("u-b", List.of(), List.of("src/module-b/")),
                unit("u-c", List.of("u-a", "u-b"), List.of("src/module-a/Integration.java")));
        List<TaskUnit> staged = WorkflowUnitDagValidator.validateAndStage(inputs);
        assertEquals(3, staged.size());
        assertEquals(1, staged.get(0).getStageIndex());
        assertEquals(1, staged.get(1).getStageIndex());
        assertEquals(2, staged.get(2).getStageIndex());
    }

    @Test
    void rejectsCyclicDependenciesAndOverlappingParallelFileScopes() {
        List<TaskUnitInput> cyclic = List.of(
                unit("u1", List.of("u2"), List.of("a/")),
                unit("u2", List.of("u1"), List.of("b/")));
        IllegalArgumentException cycleEx = assertThrows(IllegalArgumentException.class,
                () -> WorkflowUnitDagValidator.validateAndStage(cyclic));
        assertTrue(cycleEx.getMessage().toLowerCase().contains("cycle"));

        List<TaskUnitInput> overlapping = List.of(
                unit("u-left", List.of(), List.of("src/core/")),
                unit("u-right", List.of(), List.of("src/core/Service.java")));
        IllegalArgumentException overlapEx = assertThrows(IllegalArgumentException.class,
                () -> WorkflowUnitDagValidator.validateAndStage(overlapping));
        assertTrue(overlapEx.getMessage().contains("overlapping fileScope"));

        List<TaskUnitInput> crossRepo = List.of(
                new TaskUnitInput("u-svc-a", "A", "d", "aiflow-coder-codex",
                        List.of(), List.of("svc-a"), List.of("src/main/"), List.of(), List.of()),
                new TaskUnitInput("u-svc-b", "B", "d", "aiflow-coder-codex",
                        List.of(), List.of("svc-b"), List.of("src/main/"), List.of(), List.of()));
        List<TaskUnit> stagedCrossRepo = WorkflowUnitDagValidator.validateAndStage(crossRepo);
        assertEquals(2, stagedCrossRepo.size());
        assertEquals(1, stagedCrossRepo.get(0).getStageIndex());
        assertEquals(1, stagedCrossRepo.get(1).getStageIndex());
    }

    private static TaskUnitInput unit(String id, List<String> deps, List<String> scope) {
        return new TaskUnitInput(id, "Title " + id, "desc", "aiflow-coder-codex",
                deps, List.of("svc-a"), scope, List.of(), List.of("mvn test"));
    }
}
