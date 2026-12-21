package com.example.agentweb.app.orchestration.workflow;

import com.example.agentweb.app.orchestration.WorkflowVerdictParser;
import com.example.agentweb.domain.orchestration.OrchestrationPlan;
import com.example.agentweb.domain.orchestration.TaskUnit;

import java.util.List;

/**
 * Builds concise prompts for all 8 read-only verdict stages, isolated coding units,
 * and automatic JSON format-correction retries (D-04, P4).
 *
 * @author zhourui
 * @since 2026-12-20
 */
public final class WorkflowStagePrompts {

    private static final String VERDICT_FOOTER = "\n\nOutput MUST end with a fenced ```"
            + WorkflowVerdictParser.FENCE_TAG + " JSON object matching the exact schema.\n"
            + "Strictly READ_ONLY: do not edit files, commit, or run git push.\n";

    private WorkflowStagePrompts() {
    }

    /**
     * Builds the {@code clarify} prompt.
     *
     * @param plan owning plan
     * @return stage prompt
     */
    public static String clarify(OrchestrationPlan plan) {
        String prior = plan.getClarificationJson() == null ? "" : "\nPrior Q&A:\n" + plan.getClarificationJson();
        return "Analyze the requirement for task '" + plan.getTitle() + "'.\nRequirement:\n"
                + plan.getRequirementText() + prior
                + "\nSchema: {needsClarification:boolean, acceptanceCriteria:string[], "
                + "scope:string[], questions:[{questionId,prompt,options,required}]}" + VERDICT_FOOTER;
    }

    /**
     * Builds the {@code research} prompt including the 4-item small-feature exemption check.
     *
     * @param plan owning plan
     * @return stage prompt
     */
    public static String research(OrchestrationPlan plan) {
        return "Perform read-only codebase research for task '" + plan.getTitle() + "'.\nRequirement:\n"
                + plan.getRequirementText()
                + "\nTarget services: " + plan.getTargetServices()
                + "\nForce design flag: " + plan.isDesignRequired()
                + "\nSet designRequired=true if cross-repo, contract/DB change, high-risk flow, or new workflow."
                + "\nSchema: {facts:string[], affectedRepos:string[], reusableEntries:string[], "
                + "exempt:boolean, designRequired:boolean, exemptReason:string, estimatedFileFootprint:string[]}"
                + VERDICT_FOOTER;
    }

    /**
     * Builds the {@code design} prompt.
     *
     * @param plan         owning plan
     * @param reviewNotes  optional prior P1 review comments
     * @return stage prompt
     */
    public static String design(OrchestrationPlan plan, String reviewNotes) {
        String rework = (reviewNotes == null || reviewNotes.isBlank()) ? ""
                : "\nAddress prior design review feedback:\n" + reviewNotes;
        return "Draft the technical design for task '" + plan.getTitle() + "'.\nRequirement:\n"
                + plan.getRequirementText() + rework
                + "\nSchema: {summary:string, architecture:string, contracts:string[], "
                + "fileFootprint:string[], risks:string[], markdownContent:string}" + VERDICT_FOOTER;
    }

    /**
     * Builds the independent {@code design-review} prompt.
     *
     * @param plan           owning plan
     * @param designMarkdown design artifact content
     * @return stage prompt
     */
    public static String designReview(OrchestrationPlan plan, String designMarkdown) {
        return "Independently review the technical design for '" + plan.getTitle() + "'.\n"
                + "Check facts, runtime/auth boundaries, DDD layering, compatibility, and rollback.\nDesign:\n"
                + designMarkdown
                + "\nSchema: {passed:boolean, p1Issues:string[], p2Issues:string[], summary:string}"
                + VERDICT_FOOTER;
    }

    /**
     * Builds the {@code split-tasks} prompt.
     *
     * @param plan          owning plan
     * @param contextDoc    approved design or research summary
     * @return stage prompt
     */
    public static String splitTasks(OrchestrationPlan plan, String contextDoc) {
        return "Decompose task '" + plan.getTitle() + "' into atomic non-overlapping TaskUnits.\n"
                + "Parallel write units MUST have disjoint fileScope.\nContext:\n" + contextDoc
                + "\nSchema: {units:[{unitId,title,description,roleMention,dependsOn,"
                + "repos,fileScope,deniedPaths,verifyCommands}]}" + VERDICT_FOOTER;
    }

    /**
     * Builds the isolated write-unit coding prompt.
     *
     * @param unit        atomic task unit
     * @param feedback    optional prior code-review or test-fix feedback
     * @return coding prompt
     */
    public static String codeUnit(TaskUnit unit, String feedback) {
        String fix = (feedback == null || feedback.isBlank()) ? "" : "\nFix required:\n" + feedback;
        return "Implement TaskUnit '" + unit.getUnitId() + "': " + unit.getTitle()
                + "\nDescription: " + unit.getDescription()
                + "\nAllowed fileScope (STRICT): " + unit.getFileScope()
                + "\nDenied paths (FORBIDDEN): " + unit.getDeniedPaths()
                + "\nVerify commands: " + unit.getVerifyCommands() + fix
                + "\nNEVER run git push. Stay strictly inside fileScope.\n";
    }

    /**
     * Builds the independent {@code code-review} prompt.
     *
     * @param unit         implemented task unit
     * @param codingOutput summary output from coding run
     * @return review prompt
     */
    public static String codeReview(TaskUnit unit, String codingOutput) {
        return "Independently review changes for unit '" + unit.getUnitId() + "' (" + unit.getTitle() + ").\n"
                + "Allowed fileScope: " + unit.getFileScope()
                + "\nCoding summary:\n" + codingOutput
                + "\nSchema: {passed:boolean, p1Issues:string[], p2Issues:string[], summary:string}"
                + VERDICT_FOOTER;
    }

    /**
     * Builds the independent {@code verifier} prompt expecting E1–E5 evidence.
     *
     * @param plan           owning plan
     * @param checksSummary  executed L0/L1/L2 command summary
     * @return verifier prompt
     */
    public static String verifier(OrchestrationPlan plan, String checksSummary) {
        return "Verify task '" + plan.getTitle() + "' using real command outputs below and produce E1-E5 evidence.\n"
                + "Checks:\n" + checksSummary
                + "\nSchema: {passed:boolean, evidence:{E1..E5}, gaps:string[], summary:string}" + VERDICT_FOOTER;
    }

    /**
     * Builds the {@code report} prompt for one-page acceptance reporting.
     *
     * @param plan            owning plan
     * @param evidenceSummary verified checks and diff summary
     * @return report prompt
     */
    public static String report(OrchestrationPlan plan, String evidenceSummary) {
        return "Produce a concise one-page acceptance report for '" + plan.getTitle() + "'.\nEvidence:\n"
                + evidenceSummary
                + "\nSchema: {title:string, summary:string, behaviorChanges:string[], "
                + "verifiedChecks:string[], unverifiedGaps:string[], markdownContent:string}" + VERDICT_FOOTER;
    }

    /**
     * Builds the automatic 1x format-correction retry prompt after a schema parse failure.
     *
     * @param originalPrompt original stage prompt
     * @param violations     schema validation errors
     * @return correction prompt
     */
    public static String correctionRetry(String originalPrompt, List<String> violations) {
        return originalPrompt + "\n\nPREVIOUS OUTPUT FAILED VERDICT VALIDATION:\n- "
                + String.join("\n- ", violations)
                + "\nRe-emit ONLY a valid fenced ```" + WorkflowVerdictParser.FENCE_TAG + " JSON object.";
    }
}
