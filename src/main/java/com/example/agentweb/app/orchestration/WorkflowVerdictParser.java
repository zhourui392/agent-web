package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.orchestration.WorkflowVerdictModels.ClarifyVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.CodeReviewVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.DesignReviewVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.DesignVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.ReportVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.ResearchVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.SplitTasksVerdict;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.TaskUnitInput;
import com.example.agentweb.app.orchestration.WorkflowVerdictModels.VerifierVerdict;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts and strictly validates fenced {@code workflow-verdict-json} blocks from
 * read-only child stdout across all 8 workflow stage schemas (D-04, T8).
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Component
public class WorkflowVerdictParser {

    /** Fence language marker expected on structured verdict blocks. */
    public static final String FENCE_TAG = "workflow-verdict-json";
    private static final Pattern FENCE_PATTERN = Pattern.compile(
            "```\\s*" + FENCE_TAG + "\\s*\\R([\\s\\S]*?)```", Pattern.CASE_INSENSITIVE);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Extracts the last fenced {@code workflow-verdict-json} JSON payload from stdout.
     *
     * @param stdout raw child process stdout
     * @return extracted JSON object text
     * @throws WorkflowVerdictParseException when no fenced block is present
     */
    public String extractRawJson(String stdout) {
        if (stdout == null || stdout.isBlank()) {
            throw new WorkflowVerdictParseException("EMPTY_OUTPUT",
                    List.of("stdout is empty; missing ```" + FENCE_TAG + " block"));
        }
        Matcher matcher = FENCE_PATTERN.matcher(stdout);
        String lastMatch = null;
        while (matcher.find()) {
            lastMatch = matcher.group(1).trim();
        }
        if (lastMatch == null || lastMatch.isEmpty()) {
            throw new WorkflowVerdictParseException("MISSING_FENCE",
                    List.of("Missing non-empty ```" + FENCE_TAG + " fenced JSON block"));
        }
        return lastMatch;
    }

    /**
     * Parses and validates a {@code clarify} verdict.
     *
     * @param stdout raw stdout
     * @return validated {@link ClarifyVerdict}
     */
    public ClarifyVerdict parseClarify(String stdout) {
        JsonNode root = parseObject(stdout, "clarify");
        List<String> errors = new ArrayList<>();
        requireBoolean(root, "needsClarification", errors);
        requireArray(root, "acceptanceCriteria", errors);
        requireArray(root, "scope", errors);
        requireArray(root, "questions", errors);
        failIfInvalid("clarify", errors);
        ClarifyVerdict verdict = convert(root, "clarify", ClarifyVerdict.class);
        if (verdict.needsClarification() && (verdict.questions() == null || verdict.questions().isEmpty())) {
            throw new WorkflowVerdictParseException("clarify",
                    List.of("questions must be non-empty when needsClarification=true"));
        }
        return verdict;
    }

    /**
     * Parses and validates a {@code research} verdict.
     *
     * @param stdout raw stdout
     * @return validated {@link ResearchVerdict}
     */
    public ResearchVerdict parseResearch(String stdout) {
        JsonNode root = parseObject(stdout, "research");
        List<String> errors = new ArrayList<>();
        requireArray(root, "facts", errors);
        requireArray(root, "affectedRepos", errors);
        requireBoolean(root, "exempt", errors);
        requireBoolean(root, "designRequired", errors);
        failIfInvalid("research", errors);
        return convert(root, "research", ResearchVerdict.class);
    }

    /**
     * Parses and validates a {@code design} verdict.
     *
     * @param stdout raw stdout
     * @return validated {@link DesignVerdict}
     */
    public DesignVerdict parseDesign(String stdout) {
        JsonNode root = parseObject(stdout, "design");
        List<String> errors = new ArrayList<>();
        requireNonBlankString(root, "summary", errors);
        requireNonBlankString(root, "architecture", errors);
        requireNonBlankString(root, "markdownContent", errors);
        failIfInvalid("design", errors);
        return convert(root, "design", DesignVerdict.class);
    }

    /**
     * Parses and validates a {@code design-review} verdict.
     *
     * @param stdout raw stdout
     * @return validated {@link DesignReviewVerdict}
     */
    public DesignReviewVerdict parseDesignReview(String stdout) {
        JsonNode root = parseObject(stdout, "design-review");
        List<String> errors = new ArrayList<>();
        requireBoolean(root, "passed", errors);
        requireArray(root, "p1Issues", errors);
        requireNonBlankString(root, "summary", errors);
        failIfInvalid("design-review", errors);
        return convert(root, "design-review", DesignReviewVerdict.class);
    }

    /**
     * Parses and validates a {@code split-tasks} verdict.
     *
     * @param stdout raw stdout
     * @return validated {@link SplitTasksVerdict}
     */
    public SplitTasksVerdict parseSplitTasks(String stdout) {
        JsonNode root = parseObject(stdout, "split-tasks");
        List<String> errors = new ArrayList<>();
        requireArray(root, "units", errors);
        failIfInvalid("split-tasks", errors);
        SplitTasksVerdict verdict = convert(root, "split-tasks", SplitTasksVerdict.class);
        if (verdict.units() == null || verdict.units().isEmpty()) {
            throw new WorkflowVerdictParseException("split-tasks", List.of("units must be non-empty"));
        }
        for (TaskUnitInput unit : verdict.units()) {
            if (isBlank(unit.unitId()) || isBlank(unit.title())) {
                throw new WorkflowVerdictParseException("split-tasks",
                        List.of("Every unit must provide non-blank unitId and title"));
            }
        }
        return verdict;
    }

    /**
     * Parses and validates a {@code code-review} verdict.
     *
     * @param stdout raw stdout
     * @return validated {@link CodeReviewVerdict}
     */
    public CodeReviewVerdict parseCodeReview(String stdout) {
        JsonNode root = parseObject(stdout, "code-review");
        List<String> errors = new ArrayList<>();
        requireBoolean(root, "passed", errors);
        requireArray(root, "p1Issues", errors);
        requireNonBlankString(root, "summary", errors);
        failIfInvalid("code-review", errors);
        return convert(root, "code-review", CodeReviewVerdict.class);
    }

    /**
     * Parses and validates a {@code verifier} verdict.
     *
     * @param stdout raw stdout
     * @return validated {@link VerifierVerdict}
     */
    public VerifierVerdict parseVerifier(String stdout) {
        JsonNode root = parseObject(stdout, "verifier");
        List<String> errors = new ArrayList<>();
        requireBoolean(root, "passed", errors);
        requireObject(root, "evidence", errors);
        requireNonBlankString(root, "summary", errors);
        failIfInvalid("verifier", errors);
        VerifierVerdict verdict = convert(root, "verifier", VerifierVerdict.class);
        if (verdict.passed() && (verdict.evidence() == null || verdict.evidence().isEmpty())) {
            throw new WorkflowVerdictParseException("verifier",
                    List.of("evidence map must be non-empty when passed=true"));
        }
        return verdict;
    }

    /**
     * Parses and validates a {@code report} verdict.
     *
     * @param stdout raw stdout
     * @return validated {@link ReportVerdict}
     */
    public ReportVerdict parseReport(String stdout) {
        JsonNode root = parseObject(stdout, "report");
        List<String> errors = new ArrayList<>();
        requireNonBlankString(root, "title", errors);
        requireNonBlankString(root, "summary", errors);
        requireNonBlankString(root, "markdownContent", errors);
        failIfInvalid("report", errors);
        return convert(root, "report", ReportVerdict.class);
    }

    private JsonNode parseObject(String stdout, String schema) {
        String raw = extractRawJson(stdout);
        try {
            JsonNode node = MAPPER.readTree(raw);
            if (node == null || !node.isObject()) {
                throw new WorkflowVerdictParseException(schema, List.of("Verdict JSON must be an object"));
            }
            return node;
        } catch (JsonProcessingException ex) {
            throw new WorkflowVerdictParseException(schema,
                    List.of("Malformed JSON: " + ex.getOriginalMessage()));
        }
    }

    private <T> T convert(JsonNode root, String schema, Class<T> type) {
        try {
            return MAPPER.treeToValue(root, type);
        } catch (JsonProcessingException ex) {
            throw new WorkflowVerdictParseException(schema,
                    List.of("Schema conversion failed: " + ex.getOriginalMessage()));
        }
    }

    private static void requireBoolean(JsonNode root, String field, List<String> errors) {
        JsonNode node = root.get(field);
        if (node == null || !node.isBoolean()) {
            errors.add("Missing or non-boolean field: " + field);
        }
    }

    private static void requireNonBlankString(JsonNode root, String field, List<String> errors) {
        JsonNode node = root.get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            errors.add("Missing or blank string field: " + field);
        }
    }

    private static void requireArray(JsonNode root, String field, List<String> errors) {
        JsonNode node = root.get(field);
        if (node == null || !node.isArray()) {
            errors.add("Missing or non-array field: " + field);
        }
    }

    private static void requireObject(JsonNode root, String field, List<String> errors) {
        JsonNode node = root.get(field);
        if (node == null || !node.isObject()) {
            errors.add("Missing or non-object field: " + field);
        }
    }

    private static void failIfInvalid(String schema, List<String> errors) {
        if (!errors.isEmpty()) {
            throw new WorkflowVerdictParseException(schema, errors);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * Exception carrying structured schema violations to drive automatic 1x correction retries.
     *
     * @author zhourui
     * @since 2026-12-20
     */
    public static final class WorkflowVerdictParseException extends IllegalArgumentException {

        private final String schema;
        private final List<String> violations;

        /**
         * Constructs a parse exception.
         *
         * @param schema     target schema name
         * @param violations specific validation failures
         */
        public WorkflowVerdictParseException(String schema, List<String> violations) {
            super("Invalid verdict for schema '" + schema + "': " + String.join("; ", violations));
            this.schema = schema;
            this.violations = violations == null ? List.of() : List.copyOf(violations);
        }

        /**
         * Returns the target schema name.
         *
         * @return schema name
         */
        public String getSchema() {
            return schema;
        }

        /**
         * Returns immutable list of schema violation messages.
         *
         * @return violation details
         */
        public List<String> getViolations() {
            return violations;
        }
    }
}
