package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.orchestration.WorkflowArtifactStore.ArtifactWriteRequest;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.ClarifyVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.CodeReviewVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.DesignReviewVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.DesignVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.ReportVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.ResearchVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.SplitTasksVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.VerifierVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictParser.WorkflowVerdictParseException;
import com.example.agentweb.domain.orchestration.StageArtifact;
import com.example.agentweb.domain.shared.CanonicalHashing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests all 8 stdout fenced verdict schemas, malformed JSON rejection, and safe artifact
 * storage with SHA-256 digests and path-traversal protection (T8).
 *
 * @author zhourui
 * @since 2026-12-20
 */
class WorkflowVerdictParserTest {

    private static final Instant T0 = Instant.parse("2026-12-20T02:00:00Z");
    private final WorkflowVerdictParser parser = new WorkflowVerdictParser();

    @TempDir
    Path tempDir;

    @Test
    void parsesAllEightWorkflowVerdictSchemas() {
        ClarifyVerdict clarify = parser.parseClarify(fence("""
                {"needsClarification":true,"acceptanceCriteria":["AC1"],"scope":["api"],
                 "questions":[{"questionId":"q1","prompt":"Merge default?","options":["KEEP","MERGE"],"required":true}]}
                """));
        assertTrue(clarify.needsClarification());
        assertEquals("q1", clarify.questions().get(0).questionId());

        ResearchVerdict research = parser.parseResearch(fence("""
                {"facts":["f1"],"affectedRepos":["agent-web"],"reusableEntries":["E1"],
                 "exempt":false,"designRequired":true,"exemptReason":"","estimatedFileFootprint":["src/"]}
                """));
        assertTrue(research.designRequired());

        DesignVerdict design = parser.parseDesign(fence("""
                {"summary":"Add lanes","architecture":"DDD 4-layer","contracts":["POST /api"],
                 "fileFootprint":["src/"],"risks":["locks"],"markdownContent":"# Design"}
                """));
        assertEquals("# Design", design.markdownContent());

        DesignReviewVerdict designReview = parser.parseDesignReview(fence("""
                {"passed":false,"p1Issues":["missing rollback"],"p2Issues":[],"summary":"Rework"}
                """));
        assertFalse(designReview.passed());
        assertEquals(1, designReview.p1Issues().size());

        SplitTasksVerdict split = parser.parseSplitTasks(fence("""
                {"units":[{"unitId":"u1","title":"Domain","description":"d","roleMention":"coder",
                  "dependsOn":[],"repos":["agent-web"],"fileScope":["src/"],"deniedPaths":[],"verifyCommands":[]}]}
                """));
        assertEquals("u1", split.units().get(0).unitId());

        CodeReviewVerdict codeReview = parser.parseCodeReview(fence("""
                {"passed":true,"p1Issues":[],"p2Issues":["rename var"],"summary":"Looks clean"}
                """));
        assertTrue(codeReview.passed());

        VerifierVerdict verifier = parser.parseVerifier(fence("""
                {"passed":true,"evidence":{"E1":"mvn test ok","E2":"db checked"},"gaps":[],"summary":"Verified"}
                """));
        assertEquals("mvn test ok", verifier.evidence().get("E1"));

        ReportVerdict report = parser.parseReport(fence("""
                {"title":"Done","summary":"Summary","behaviorChanges":["b1"],
                 "verifiedChecks":["T1"],"unverifiedGaps":[],"markdownContent":"# Report"}
                """));
        assertEquals("Done", report.title());
    }

    @Test
    void rejectsMissingFenceMalformedJsonAndInvalidSchemasWithViolationDetails() {
        assertThrows(WorkflowVerdictParseException.class, () -> parser.parseClarify("no block here"));
        WorkflowVerdictParseException malformed = assertThrows(WorkflowVerdictParseException.class,
                () -> parser.parseDesign(fence("{not-valid-json}")));
        assertEquals("design", malformed.getSchema());
        assertFalse(malformed.getViolations().isEmpty());

        WorkflowVerdictParseException emptyQuestions = assertThrows(WorkflowVerdictParseException.class,
                () -> parser.parseClarify(fence("""
                        {"needsClarification":true,"acceptanceCriteria":[],"scope":[],"questions":[]}
                        """)));
        assertTrue(emptyQuestions.getViolations().get(0).contains("questions"));

        assertThrows(WorkflowVerdictParseException.class,
                () -> parser.parseVerifier(fence("{\"passed\":true,\"evidence\":{},\"gaps\":[],\"summary\":\"ok\"}")));
        assertThrows(WorkflowVerdictParseException.class,
                () -> parser.parseSplitTasks(fence("{\"units\":[]}")));
    }

    @Test
    void selectsLastValidFenceBlockWhenMultipleAppearInStdout() {
        String combined = "draft:\n" + fence("{\"passed\":false,\"p1Issues\":[\"old\"],\"summary\":\"old\"}")
                + "\nfinal:\n" + fence("{\"passed\":true,\"p1Issues\":[],\"summary\":\"final\"}");
        CodeReviewVerdict verdict = parser.parseCodeReview(combined);
        assertTrue(verdict.passed());
        assertEquals("final", verdict.summary());
    }

    @Test
    void persistsHashedArtifactsAndBlocksPathTraversal() {
        WorkflowArtifactStore store = new WorkflowArtifactStore(tempDir.toString());
        String content = "# Design\nContent";
        StageArtifact artifact = store.saveArtifact(new ArtifactWriteRequest(
                "plan-1", "DESIGNING", "DESIGN_DOC", "design/v1.md", content, "v1 design", T0));
        assertEquals(CanonicalHashing.sha256(content), artifact.sha256());
        assertEquals("design/v1.md", artifact.relativePath());
        assertEquals(content, store.readArtifactText("plan-1", "design/v1.md"));

        assertThrows(SecurityException.class, () -> store.saveArtifact(new ArtifactWriteRequest(
                "plan-1", "DESIGNING", "DESIGN_DOC", "../escape.md", "bad", "escape", T0)));
        assertThrows(SecurityException.class, () -> store.readArtifactText("plan-1", "../../etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> store.saveArtifact(new ArtifactWriteRequest(
                "../bad", "DESIGNING", "DESIGN_DOC", "a.md", "bad", "bad", T0)));
    }

    private static String fence(String json) {
        return "Reasoning...\n```workflow-verdict-json\n" + json + "\n```\nDone.";
    }
}
