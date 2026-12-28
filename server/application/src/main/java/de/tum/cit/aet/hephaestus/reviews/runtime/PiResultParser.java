package de.tum.cit.aet.hephaestus.reviews.runtime;

import com.fasterxml.jackson.annotation.JsonCreator;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.runtime.AgentResult;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxResult;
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
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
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

    /** Logs the failure's type only: a parser message can quote the runner's output. */
    private void recordFailure(String stage, Exception e) {
        log.warn("Failed to parse Pi {} output: {}", stage, e.getClass().getSimpleName());
        meterRegistry
                .counter(AgentMetrics.AGENT_PI_RESULT_PARSE_FAILURE, Tags.of("stage", stage))
                .increment();
    }
}
