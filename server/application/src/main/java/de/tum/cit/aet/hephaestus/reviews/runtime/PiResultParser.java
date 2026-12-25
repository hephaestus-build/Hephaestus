package de.tum.cit.aet.hephaestus.reviews.runtime;

import com.fasterxml.jackson.annotation.JsonCreator;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.runtime.AgentResult;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxResult;
import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptRunStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptStopReason;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Malformed primary output cannot establish success; malformed auxiliary output drops only that auxiliary data. */
@Service
public class PiResultParser {

    private static final Logger log = LoggerFactory.getLogger(PiResultParser.class);

    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final DistributionSummary eligiblePractices;
    private final DistributionSummary evaluatedPractices;
    private final DistributionSummary practiceCoverageRatio;
    private final Counter zeroEvaluatedReviews;
    private final AtomicLong lastZeroEvaluated = new AtomicLong();

    public PiResultParser(ObjectMapper objectMapper, MeterRegistry meterRegistry) {
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.eligiblePractices = DistributionSummary.builder(AgentMetrics.AGENT_REVIEW_PRACTICE_COVERAGE_ELIGIBLE)
                .description("Eligible practices per review run.")
                .register(meterRegistry);
        this.evaluatedPractices = DistributionSummary.builder(AgentMetrics.AGENT_REVIEW_PRACTICE_COVERAGE_EVALUATED)
                .description("Evaluated practices per review run.")
                .register(meterRegistry);
        this.practiceCoverageRatio = DistributionSummary.builder(AgentMetrics.AGENT_REVIEW_PRACTICE_COVERAGE_RATIO)
                .description("Fraction of eligible practices evaluated per review run.")
                .maximumExpectedValue(1.0)
                .register(meterRegistry);
        this.zeroEvaluatedReviews = Counter.builder(AgentMetrics.AGENT_REVIEW_ZERO_EVALUATED)
                .description("Review attempts reporting eligible practices and zero evaluated practices")
                .register(meterRegistry);
        Gauge.builder(
                        AgentMetrics.AGENT_REVIEW_LAST_ZERO_EVALUATED_TIMESTAMP_SECONDS,
                        lastZeroEvaluated,
                        AtomicLong::get)
                .description(
                        "Unix time of this process's most recent review attempt with eligible practices and none evaluated")
                .register(meterRegistry);
    }

    /**
     * Parse the sandbox result, falling back to {@code review-state.json} when {@code result.json} is absent. A run
     * with no readable result is not a success, whatever its exit code.
     */
    public AgentResult parse(SandboxResult sandboxResult) {
        boolean success = sandboxResult.exitCode() == 0 && !sandboxResult.timedOut();
        Map<String, Object> output = new HashMap<>();
        output.put("exitCode", sandboxResult.exitCode());
        output.put("timedOut", sandboxResult.timedOut());
        addWatchdogState(output, sandboxResult.outputFiles().get("watchdog-killed.json"));
        AgentResult.LlmUsage usage = parseUsage(sandboxResult.outputFiles().get("usage.json"));
        addRunnerDebug(output, sandboxResult.outputFiles().get("runner-debug.json"));
        addPracticeCoverage(output, sandboxResult.outputFiles().get("practice-coverage.json"));
        // A malformed primary result is the run's answer; the review-state backup stands in only for a missing one.
        byte[] resultFile = sandboxResult.outputFiles().get("result.json");
        if (resultFile == null) {
            resultFile = buildResultFromReviewState(sandboxResult.outputFiles().get("review-state.json"));
        } else if (practiceResultsOf(resultFile, "result") == null) {
            resultFile = null;
        }
        if (resultFile == null) {
            return new AgentResult(false, output, usage);
        }
        output.put("rawOutput", new String(resultFile, StandardCharsets.UTF_8));
        return new AgentResult(success, output, usage);
    }

    /**
     * The runner writes its result files with {@code JSON.stringify}: one JSON object and nothing around it. Anything
     * else is refused, never repaired or extracted from text.
     */
    private @Nullable JsonNode practiceResultsOf(byte[] file, String stage) {
        try {
            JsonNode root = objectMapper
                    .readerFor(JsonNode.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(file);
            JsonNode practiceResults = root != null && root.isObject() ? root.get("results") : null;
            if (practiceResults != null && practiceResults.isArray()) {
                return practiceResults;
            }
            recordFailure(stage, new IllegalArgumentException("no results array"));
        } catch (JacksonException e) {
            recordFailure(stage, e);
        }
        return null;
    }

    /** The output key of how many practices the runner evaluated, when its coverage file says. */
    public static final String PRACTICES_EVALUATED = "practicesEvaluated";

    void addPracticeCoverage(Map<String, Object> output, byte @Nullable [] coverageFile) {
        if (coverageFile == null || coverageFile.length == 0) return;
        try {
            JsonNode coverage = objectMapper.readTree(coverageFile);
            int eligible = coverage.path("eligible").asInt(-1);
            int evaluated = coverage.path("evaluated").asInt(-1);
            JsonNode outcomes = coverage.path("outcomes");
            if (!validCoverage(eligible, evaluated, outcomes)) {
                throw new IllegalArgumentException("invalid practice coverage");
            }
            output.put(PRACTICES_EVALUATED, evaluated);
            eligiblePractices.record(eligible);
            evaluatedPractices.record(evaluated);
            if (eligible > 0) {
                practiceCoverageRatio.record((double) evaluated / eligible);
                if (evaluated == 0) {
                    lastZeroEvaluated.accumulateAndGet(Instant.now().getEpochSecond(), Math::max);
                    zeroEvaluatedReviews.increment();
                }
            }
            log.info(
                    "Practice review coverage: evaluated={}, eligible={}, ratio={}",
                    evaluated,
                    eligible,
                    eligible == 0 ? "n/a" : (double) evaluated / eligible);
        } catch (JacksonException | IllegalArgumentException e) {
            recordFailure("practice_coverage", e);
        }
    }

    private static boolean validCoverage(int eligible, int evaluated, JsonNode outcomes) {
        if (eligible < 0
                || evaluated < 0
                || evaluated > eligible
                || !outcomes.isArray()
                || outcomes.size() != eligible) {
            return false;
        }
        Set<String> slugs = new HashSet<>();
        int evaluatedOutcomes = 0;
        for (JsonNode outcome : outcomes) {
            String slug = outcome.path("practiceSlug").asString(null);
            String value = outcome.path("outcome").asString();
            if (slug == null || slug.isBlank() || !slugs.add(slug)) return false;
            if ("EVALUATED".equals(value)) evaluatedOutcomes++;
            else if (!"NOT_REACHED".equals(value)) return false;
        }
        return evaluatedOutcomes == evaluated;
    }

    AgentResult.@Nullable LlmUsage parseUsage(byte @Nullable [] usageFile) {
        if (usageFile == null || usageFile.length == 0) {
            return null;
        }
        try {
            UsageFile usage = objectMapper
                    .readerFor(UsageFile.class)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(usageFile);
            if (usage.totalCalls() <= 0) return null;
            return new AgentResult.LlmUsage(
                    usage.model(),
                    usage.inputTokens(),
                    usage.outputTokens(),
                    usage.reasoningTokens(),
                    usage.cacheReadTokens(),
                    usage.cacheWriteTokens(),
                    usage.costUsd(),
                    usage.totalCalls());
        } catch (JacksonException | IllegalArgumentException e) {
            recordFailure("usage", e);
            return null;
        }
    }

    private record UsageFile(
            @Nullable String model,
            @Nullable Integer inputTokens,
            @Nullable Integer outputTokens,
            @Nullable Integer reasoningTokens,
            @Nullable Integer cacheReadTokens,
            @Nullable Integer cacheWriteTokens,
            @Nullable Double costUsd,
            int totalCalls) {
        @JsonCreator
        UsageFile {
            for (Integer tokens :
                    Arrays.asList(inputTokens, outputTokens, reasoningTokens, cacheReadTokens, cacheWriteTokens))
                if (tokens != null && tokens < 0) throw new IllegalArgumentException("Usage cannot be negative");
            if (costUsd != null && (!Double.isFinite(costUsd) || costUsd < 0))
                throw new IllegalArgumentException("Usage cost must be finite and non-negative");
            if (totalCalls < 0) throw new IllegalArgumentException("Usage calls cannot be negative");
        }
    }

    void addRunnerDebug(Map<String, Object> output, byte @Nullable [] runnerDebugFile) {
        if (runnerDebugFile == null || runnerDebugFile.length == 0) {
            return;
        }
        try {
            output.put("runnerDebug", objectMapper.readValue(runnerDebugFile, Object.class));
        } catch (JacksonException e) {
            recordFailure("runner_debug", e);
        }
    }

    void addWatchdogState(Map<String, Object> output, byte @Nullable [] watchdogFile) {
        if (watchdogFile == null || watchdogFile.length == 0) {
            return;
        }
        try {
            output.put("watchdogKilled", objectMapper.readValue(watchdogFile, Object.class));
        } catch (JacksonException e) {
            recordFailure("watchdog", e);
        }
    }

    byte @Nullable [] buildResultFromReviewState(byte @Nullable [] reviewStateFile) {
        if (reviewStateFile == null || reviewStateFile.length == 0) {
            return null;
        }
        JsonNode practiceResults = practiceResultsOf(reviewStateFile, "review_state");
        if (practiceResults == null || practiceResults.isEmpty()) {
            return null;
        }
        Map<String, Object> assembled = new LinkedHashMap<>();
        assembled.put("contractVersion", SandboxLayout.PRACTICE_CONTRACT_VERSION);
        assembled.put("results", practiceResults);
        return objectMapper.writeValueAsBytes(assembled);
    }

    /**
     * One admitted practice's program run, as {@link SandboxLayout#PRACTICE_SCRIPT_REPORT_FILE} reported it.
     *
     * @param programDigest the SHA-256 of the staged script as the runner reported it; null for the built-in
     * @param stopReason why the program stopped without a candidate; null when it returned one, and when no valid
     *     entry names the practice
     * @param calls the calls the program made, {@code {review}}; null when no valid entry names the practice
     * @param coverageReached the reads the program's host counted; null when no valid entry names the practice
     * @param reviewSessions what the practice's review sessions did as the runner counted it,
     *     {@code {modelCalls, evidenceRefusals, formatRefusals}}; null when the report does not say. These are the
     *     runner's own counts, not the calls that the proxy billed.
     * @param error the first line of the program's error, at most {@link #PRACTICE_SCRIPT_ERROR_MAX_LENGTH}
     *     characters; {@code null} unless it failed and the runner named the error
     * @param startedAgoMs how long before the report the program started; {@code null} when it did not start or was cut
     *     off before it ended, or the runner did not say
     * @param durationMs how long the program ran; {@code null} when it did not start or did not finish, or the runner
     *     did not say
     */
    public record PracticeScriptRunReport(
            String practiceSlug,
            ScriptRunStatus status,
            ScriptKind programKind,
            @Nullable String programDigest,
            @Nullable ScriptStopReason stopReason,
            @Nullable Map<String, Integer> calls,
            @Nullable Map<String, Integer> coverageReached,
            @Nullable Map<String, Integer> reviewSessions,
            @Nullable String error,
            @Nullable Integer startedAgoMs,
            @Nullable Integer durationMs) {
        public PracticeScriptRunReport {
            calls = calls == null ? null : Map.copyOf(calls);
            coverageReached = coverageReached == null ? null : Map.copyOf(coverageReached);
            reviewSessions = reviewSessions == null ? null : Map.copyOf(reviewSessions);
        }

        /** An admitted practice for which no valid entry says how its program ended. */
        static PracticeScriptRunReport notFinished(String practiceSlug, ScriptKind programKind) {
            return new PracticeScriptRunReport(
                    practiceSlug,
                    ScriptRunStatus.NOT_FINISHED,
                    programKind,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
        }
    }

    static final int PRACTICE_SCRIPT_REPORT_VERSION = 3;

    static final int PRACTICE_SCRIPT_REPORT_MAX_BYTES = 1024 * 1024;
    static final int PRACTICE_SCRIPT_REPORT_MAX_ENTRIES = 2560;

    public static final int PRACTICE_SCRIPT_ERROR_MAX_LENGTH = 500;

    private static final Pattern CONTROL = Pattern.compile("\\p{Cc}");
    private static final Pattern BLANK_START = Pattern.compile("^[\\p{Cc}\\p{Z}]+");
    private static final Pattern BLANK_END = Pattern.compile("[\\p{Cc}\\p{Z}]+\\z");
    private static final Pattern LINE_END = Pattern.compile("[\\r\\n]");
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");

    private static final Map<String, ScriptRunStatus> PRACTICE_SCRIPT_STATUSES = Map.of(
            "ok", ScriptRunStatus.OK,
            "withheld", ScriptRunStatus.WITHHELD,
            "not-finished", ScriptRunStatus.NOT_FINISHED,
            "failed", ScriptRunStatus.FAILED,
            "not-reached", ScriptRunStatus.NOT_REACHED);

    private static final Map<String, ScriptKind> PROGRAM_KINDS =
            Map.of("builtin", ScriptKind.BUILTIN, "custom", ScriptKind.CUSTOM);

    private static final Map<String, ScriptStopReason> STOP_REASONS = Arrays.stream(ScriptStopReason.values())
            .collect(Collectors.toUnmodifiableMap(
                    reason -> reason == ScriptStopReason.INVALID_SCRIPT
                            ? "invalid-program"
                            : reason.name().toLowerCase(Locale.ROOT).replace('_', '-'),
                    reason -> reason));

    public static final List<String> CALL_KINDS = List.of("review");

    private static final List<String> COVERAGE_COUNTS = List.of("reads", "truncatedReads", "failedReads");

    private static final List<String> REVIEW_SESSION_COUNTS =
            List.of("modelCalls", "evidenceRefusals", "formatRefusals");

    private static final Set<String> ENTRY_KEYS = Set.of(
            "practiceSlug",
            "program",
            "status",
            "stopReason",
            "error",
            "calls",
            "coverageReached",
            "reviewSessions",
            "startedAgoMs",
            "durationMs");

    /**
     * The program runs of one attempt, exactly one per admitted practice. A practice gets {@link
     * ScriptRunStatus#NOT_FINISHED} when no valid entry says how its program ended: the report is missing, unreadable or
     * truncated before it, or does not name it, or its entry is a duplicate or outside the contract. An entry of a
     * practice that the job did not admit is dropped. Each unreadable or invalid report and each dropped, duplicate or
     * invalid entry is counted as a parse failure. A missing or empty report and an unnamed practice are not.
     *
     * <p>A report never creates a verdict: it only explains execution.
     *
     * @param admitted the program kind of each admitted practice, by slug: custom when its commit holds a script
     */
    public List<PracticeScriptRunReport> parsePracticeScriptReport(
            byte @Nullable [] reportFile, Map<String, ScriptKind> admitted) {
        Map<String, PracticeScriptRunReport> runs = reportedRuns(practiceScriptEntries(reportFile), admitted);
        admitted.forEach((slug, kind) -> runs.putIfAbsent(slug, PracticeScriptRunReport.notFinished(slug, kind)));
        return List.copyOf(runs.values());
    }

    /** The entries of the report; empty when there is none to read. */
    private Iterable<JsonNode> practiceScriptEntries(byte @Nullable [] reportFile) {
        if (reportFile == null || reportFile.length == 0) {
            return List.of();
        }
        if (reportFile.length > PRACTICE_SCRIPT_REPORT_MAX_BYTES) {
            recordFailure("practice_script_report", new IllegalArgumentException("report too large"));
            return List.of();
        }
        JsonNode root;
        try {
            root = objectMapper
                    .readerFor(JsonNode.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(reportFile);
        } catch (JacksonException e) {
            recordFailure("practice_script_report", e);
            return List.of();
        }
        JsonNode entries = root != null && root.isObject() ? root.get("practices") : null;
        JsonNode truncated = root != null && root.isObject() ? root.get("truncated") : null;
        JsonNode version = root != null && root.isObject() ? root.get("schemaVersion") : null;
        if (version == null
                || !version.isIntegralNumber()
                || version.asInt() != PRACTICE_SCRIPT_REPORT_VERSION
                || entries == null
                || !entries.isArray()
                || entries.size() > PRACTICE_SCRIPT_REPORT_MAX_ENTRIES
                || truncated == null
                || !truncated.isBoolean()) {
            recordFailure(
                    "practice_script_report",
                    new IllegalArgumentException(
                            "no report schema version 3, bounded practices array or truncation flag"));
            return List.of();
        }
        return entries;
    }

    private Map<String, PracticeScriptRunReport> reportedRuns(
            Iterable<JsonNode> entries, Map<String, ScriptKind> admitted) {
        Set<String> named = new HashSet<>();
        Map<String, PracticeScriptRunReport> runs = new TreeMap<>();
        for (JsonNode entry : entries) {
            String slug = entry.path("practiceSlug").isString()
                    ? entry.path("practiceSlug").asString()
                    : null;
            if (slug == null || !admitted.containsKey(slug)) {
                recordFailure("practice_script_report", new IllegalArgumentException("entry for no admitted practice"));
                continue;
            }
            boolean first = named.add(slug);
            PracticeScriptRunReport run = practiceScriptRun(slug, entry, admitted.get(slug));
            if (run == null || !first) {
                recordFailure("practice_script_report", new IllegalArgumentException("invalid or duplicate entry"));
                runs.remove(slug);
                continue;
            }
            runs.put(slug, run);
        }
        return runs;
    }

    private static @Nullable PracticeScriptRunReport practiceScriptRun(
            String slug, JsonNode entry, @Nullable ScriptKind admittedKind) {
        if (!entry.isObject() || !ENTRY_KEYS.containsAll(entry.propertyNames())) return null;
        ScriptRunStatus status =
                PRACTICE_SCRIPT_STATUSES.get(entry.path("status").asString(""));
        JsonNode program = entry.path("program");
        ScriptKind kind = PROGRAM_KINDS.get(program.path("kind").asString(""));
        JsonNode digestNode = program.path("digest");
        String digest =
                digestNode.isString() && DIGEST.matcher(digestNode.asString()).matches() ? digestNode.asString() : null;
        if (status == null
                || kind == null
                || kind != admittedKind
                || !program.isObject()
                || (kind == ScriptKind.CUSTOM ? digest == null : !digestNode.isNull())) {
            return null;
        }
        JsonNode stop = entry.path("stopReason");
        ScriptStopReason stopReason = stop.isString() ? STOP_REASONS.get(stop.asString()) : null;
        // A run that returned a candidate stopped for no reason; every other run names one.
        if ((status == ScriptRunStatus.OK) != stop.isNull() || (!stop.isNull() && stopReason == null)) {
            return null;
        }
        Map<String, Integer> calls = counts(entry.path("calls"), CALL_KINDS);
        Map<String, Integer> coverage = counts(entry.path("coverageReached"), COVERAGE_COUNTS);
        // The runner omits the review-session counts when it has none.
        Map<String, Integer> sessions =
                entry.has("reviewSessions") ? counts(entry.path("reviewSessions"), REVIEW_SESSION_COUNTS) : null;
        if (calls == null || coverage == null || (entry.has("reviewSessions") && sessions == null)) {
            return null;
        }
        // A program that did not start made no call and took no time.
        boolean started = status != ScriptRunStatus.NOT_REACHED;
        if (!started
                && (calls.values().stream().anyMatch(count -> count > 0)
                        || (sessions != null && sessions.values().stream().anyMatch(count -> count > 0)))) {
            return null;
        }
        String error = status == ScriptRunStatus.FAILED ? errorLine(entry.path("error")) : null;
        // A time only explains the run, so a missing or malformed one leaves the run without it.
        Integer startedAgoMs = started ? count(entry.path("startedAgoMs")) : null;
        Integer durationMs = started ? count(entry.path("durationMs")) : null;
        return new PracticeScriptRunReport(
                slug, status, kind, digest, stopReason, calls, coverage, sessions, error, startedAgoMs, durationMs);
    }

    private static @Nullable Map<String, Integer> counts(JsonNode node, List<String> names) {
        if (!node.isObject() || node.size() != names.size()) return null;
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String name : names) {
            Integer count = count(node.path(name));
            if (count == null) return null;
            counts.put(name, count);
        }
        return counts;
    }

    // Share error-line bounds with the runner; malformed optional errors must not invalidate the run's terminal write.
    private static @Nullable String errorLine(JsonNode error) {
        if (!error.isString()) return null;
        String text = BLANK_START.matcher(error.asString()).replaceFirst("");
        Matcher lineEnd = LINE_END.matcher(text);
        String first = lineEnd.find() ? text.substring(0, lineEnd.start()) : text;
        String cut = first.codePointCount(0, first.length()) <= PRACTICE_SCRIPT_ERROR_MAX_LENGTH
                ? first
                : first.substring(0, first.offsetByCodePoints(0, PRACTICE_SCRIPT_ERROR_MAX_LENGTH));
        String line = BLANK_END.matcher(CONTROL.matcher(cut).replaceAll(" ")).replaceFirst("");
        return line.isEmpty() || !StorableText.isStorable(line) ? null : line;
    }

    private static @Nullable Integer count(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() && value.asInt() >= 0 ? value.asInt() : null;
    }

    /** Logs the failure's type only: a parser message can quote the runner's output. */
    private void recordFailure(String stage, Exception e) {
        log.warn("Failed to parse Pi {} output: {}", stage, e.getClass().getSimpleName());
        meterRegistry
                .counter(AgentMetrics.AGENT_PI_RESULT_PARSE_FAILURE, Tags.of("stage", stage))
                .increment();
    }
}
