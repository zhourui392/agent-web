package com.example.agentweb.domain.workbench.delivery;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 需求就绪规则测试。
 *
 * @author alex
 * @since 2026-09-08
 */
class RequirementReadinessPolicyTest {

    @Test
    void should_Pass_When_StructureCompleteAndNoBlockingBusinessQuestion() {
        RequirementReadinessPolicy.ReadinessResult result =
                RequirementReadinessPolicy.evaluate(completeDocument(
                        List.of(new RequirementReadinessPolicy.OpenQuestionItem(
                                "q1", "which JDK?", "TECHNICAL",
                                true, "OPEN", null))));

        assertTrue(result.ready());
        assertTrue(result.missingFields().isEmpty());
        assertTrue(result.blockingBusinessQuestionIds().isEmpty());
    }

    @Test
    void should_Reject_When_BlockingBusinessQuestionOpen() {
        RequirementReadinessPolicy.ReadinessResult result =
                RequirementReadinessPolicy.evaluate(completeDocument(
                        List.of(new RequirementReadinessPolicy.OpenQuestionItem(
                                "q-biz", "who approves?", "BUSINESS",
                                true, "OPEN", null))));

        assertFalse(result.ready());
        assertEquals(List.of("q-biz"), result.blockingBusinessQuestionIds());
    }

    @Test
    void should_Reject_When_RequiredStructureMissing() {
        RequirementReadinessPolicy.RequirementsDocument document =
                new RequirementReadinessPolicy.RequirementsDocument(
                        "",
                        Collections.emptyList(),
                        Collections.emptyList(),
                        Collections.emptyList(),
                        Collections.emptyList(),
                        Collections.emptyList(),
                        Collections.emptyList());

        RequirementReadinessPolicy.ReadinessResult result =
                RequirementReadinessPolicy.evaluate(document);

        assertFalse(result.ready());
        assertTrue(result.missingFields().contains("goal"));
        assertTrue(result.missingFields().contains("scope.included"));
        assertTrue(result.missingFields().contains("requirements"));
        assertTrue(result.missingFields().contains("scenarios"));
    }

    private RequirementReadinessPolicy.RequirementsDocument completeDocument(
            List<RequirementReadinessPolicy.OpenQuestionItem> questions) {
        return new RequirementReadinessPolicy.RequirementsDocument(
                "ship handoff",
                List.of("workbench delivery"),
                List.of("auto deploy"),
                List.of(new RequirementReadinessPolicy.RequirementItem(
                        "R1", "confirm then design", "PROPOSED")),
                List.of(new RequirementReadinessPolicy.ScenarioItem(
                        "S1", List.of("R1"),
                        "candidate ready", "user confirms", "design starts")),
                Collections.emptyList(),
                questions);
    }
}
