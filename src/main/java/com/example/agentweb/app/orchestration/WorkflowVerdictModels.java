package com.example.agentweb.app.orchestration;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/**
 * Typed immutable verdict records for all 8 read-only workflow stages (D-04, T8).
 *
 * @author zhourui
 * @since 2026-12-20
 */
public final class WorkflowVerdictModels {

    private WorkflowVerdictModels() {
    }

    /** Clarification question entry emitted by {@code CLARIFYING}.
     * @param questionId unique question identifier
     * @param prompt user-facing question text
     * @param options optional discrete choices
     * @param required whether answer is mandatory
     * @since 2026-12-20 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ClarificationQuestion(
            String questionId,
            String prompt,
            List<String> options,
            boolean required) {
    }

    /** Structured verdict for {@code clarify}.
     * @param needsClarification whether user input is required
     * @param acceptanceCriteria extracted acceptance criteria
     * @param scope identified task scope items
     * @param questions clarification questions when ambiguous
     * @since 2026-12-20 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ClarifyVerdict(
            boolean needsClarification,
            List<String> acceptanceCriteria,
            List<String> scope,
            List<ClarificationQuestion> questions) {
    }

    /** Structured verdict for {@code research}.
     * @param facts verified codebase facts
     * @param affectedRepos impacted repositories or services
     * @param reusableEntries existing reusable classes/modules
     * @param exempt whether small-feature design exemption applies
     * @param designRequired whether mandatory design phase is triggered
     * @param exemptReason rationale for exemption or escalation
     * @param estimatedFileFootprint anticipated modified paths/globs
     * @since 2026-12-20 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ResearchVerdict(
            List<String> facts,
            List<String> affectedRepos,
            List<String> reusableEntries,
            boolean exempt,
            boolean designRequired,
            String exemptReason,
            List<String> estimatedFileFootprint) {
    }

    /** Structured verdict for {@code design}.
     * @param summary concise design summary
     * @param architecture architecture decisions and boundaries
     * @param contracts API/DB/event contract changes
     * @param fileFootprint expected modified paths/globs
     * @param risks identified technical risks
     * @param markdownContent full design document markdown
     * @since 2026-12-20 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DesignVerdict(
            String summary,
            String architecture,
            List<String> contracts,
            List<String> fileFootprint,
            List<String> risks,
            String markdownContent) {
    }

    /** Structured verdict for {@code design-review}.
     * @param passed whether review passed
     * @param p1Issues blocking P1 issues
     * @param p2Issues non-blocking P2 suggestions
     * @param summary concise review verdict summary
     * @since 2026-12-20 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DesignReviewVerdict(
            boolean passed,
            List<String> p1Issues,
            List<String> p2Issues,
            String summary) {
    }

    /** Raw task unit definition emitted by {@code split-tasks}.
     * @param unitId unique unit identifier
     * @param title unit title
     * @param description unit scope description
     * @param roleMention assigned role mention name
     * @param dependsOn upstream unit IDs
     * @param repos target repo/service IDs
     * @param fileScope allowed file scope paths/globs
     * @param deniedPaths explicitly denied paths/globs
     * @param verifyCommands unit verification commands
     * @since 2026-12-20 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TaskUnitInput(
            String unitId,
            String title,
            String description,
            String roleMention,
            List<String> dependsOn,
            List<String> repos,
            List<String> fileScope,
            List<String> deniedPaths,
            List<String> verifyCommands) {
    }

    /** Structured verdict for {@code split-tasks}.
     * @param units atomic task unit definitions
     * @since 2026-12-20 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SplitTasksVerdict(List<TaskUnitInput> units) {
    }

    /** Structured verdict for {@code code-review}.
     * @param passed whether review passed
     * @param p1Issues blocking P1 findings
     * @param p2Issues non-blocking P2 findings
     * @param summary review verdict summary
     * @since 2026-12-20 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CodeReviewVerdict(
            boolean passed,
            List<String> p1Issues,
            List<String> p2Issues,
            String summary) {
    }

    /** Structured verdict for {@code verifier}.
     * @param passed whether verification passed
     * @param evidence evidence map (e.g. {@code E1}–{@code E5})
     * @param gaps unverified gaps or residual risks
     * @param summary verification summary
     * @since 2026-12-20 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record VerifierVerdict(
            boolean passed,
            Map<String, String> evidence,
            List<String> gaps,
            String summary) {
    }

    /** Structured verdict for {@code report}.
     * @param title report title
     * @param summary one-page executive summary
     * @param behaviorChanges user-observable behavior changes
     * @param verifiedChecks executed checks and outcomes
     * @param unverifiedGaps remaining unverified items
     * @param markdownContent full markdown report content
     * @since 2026-12-20 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReportVerdict(
            String title,
            String summary,
            List<String> behaviorChanges,
            List<String> verifiedChecks,
            List<String> unverifiedGaps,
            String markdownContent) {
    }
}
