package de.tum.cit.aet.hephaestus.evaluation.runs.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The trial tools publish what each code means. The values come from the Java enums, and every code that a trial can
 * store gets a next step, so a new value cannot reach a client without its meaning.
 */
class McpItemTestCodesTest extends BaseUnitTest {

    private static final JsonNode PROPERTIES =
            JsonMapper.builder().build().readTree(McpItemTest.SCHEMA).path("properties");

    /** A code at the start of a sentence, followed by its meaning. */
    private static final Pattern DESCRIBED_CODE = Pattern.compile("\\b([A-Z][A-Z_]+): ");

    @Test
    void shouldListTheJavaValuesOfStatusOutcomeAndNextStepAndLeaveTheReasonsOpen() {
        assertThat(values("status")).containsExactlyElementsOf(names(ReviewStatus.values()));
        assertThat(values("outcome")).containsExactlyElementsOf(withNull(names(CheckOutcome.values())));
        assertThat(values("nextStep")).containsExactlyElementsOf(withNull(names(McpItemTestCodes.Step.values())));
        assertThat(PROPERTIES.path("stopReason").has("enum")).isFalse();
        assertThat(PROPERTIES.path("withheldReason").has("enum")).isFalse();
    }

    @Test
    void shouldDescribeEachOutcomeAndEachStepOnceByItsExactCode() {
        assertThat(describedCodes("outcome")).containsExactlyElementsOf(names(CheckOutcome.values()));
        assertThat(describedCodes("nextStep")).containsExactlyElementsOf(names(McpItemTestCodes.Step.values()));
    }

    /**
     * The answer's nextStepText and outcomeText are the same text as the schema's descriptions, so the meaning has one
     * home. A new step or outcome without a sentence fails here.
     */
    @Test
    void shouldGiveEveryStepAndEveryOutcomeTheSentenceThatTheSchemaDescribes() {
        String steps = PROPERTIES.path("nextStep").path("description").asString();
        for (var step : McpItemTestCodes.Step.values()) {
            String sentence = Objects.requireNonNull(McpItemTestCodes.stepSentence(step.name()));
            assertThat(sentence).as(step.name()).isNotBlank().endsWith(".");
            assertThat(steps).contains(step.name() + ": " + sentence);
        }
        String outcomes = PROPERTIES.path("outcome").path("description").asString();
        for (var outcome : CheckOutcome.values()) {
            String sentence = Objects.requireNonNull(McpItemTestCodes.outcomeSentence(outcome));
            assertThat(sentence).as(outcome.name()).isNotBlank().endsWith(".");
            assertThat(outcomes).contains(outcome.name() + ": " + McpItemTestCodes.meaning(outcome) + ".");
            assertThat(sentence.toLowerCase(Locale.ROOT))
                    .isEqualTo(McpItemTestCodes.meaning(outcome).toLowerCase(Locale.ROOT) + ".");
        }
        assertThat(McpItemTestCodes.stepSentence(null)).isNull();
        assertThat(McpItemTestCodes.outcomeSentence(null)).isNull();
    }

    @Test
    void shouldNameExactlyTheTerminalStatusesAsFinal() {
        String description = PROPERTIES.path("status").path("description").asString();
        var terminal = Arrays.stream(ReviewStatus.values())
                .filter(ReviewStatus::isTerminal)
                .map(Enum::name)
                .toList();
        var open = Arrays.stream(ReviewStatus.values())
                .filter(status -> !status.isTerminal())
                .map(Enum::name)
                .toList();

        assertThat(codes(description.substring(0, description.indexOf(" are final"))))
                .containsExactlyElementsOf(terminal);
        assertThat(codes(description.substring(description.indexOf("While the status is"))))
                .containsExactlyElementsOf(open);
    }

    /** Each stop reason, candidate refusal and withholding constant, as a membership stores it, has a step. */
    @Test
    void shouldGiveEveryStoredReasonAStepAndReachEveryStepButOther() {
        var stored = Stream.of(
                        Arrays.stream(ReviewStopReason.values()).map(Enum::name),
                        Arrays.stream(CandidateRefusal.values()).map(CandidateRefusal::wireValue),
                        withholdingConstants().stream())
                .flatMap(codes -> codes)
                .toList();
        var reached = EnumSet.noneOf(McpItemTestCodes.Step.class);

        for (String code : stored) {
            var step = McpItemTestCodes.step(code);
            assertThat(step).as(code).isNotEqualTo(McpItemTestCodes.Step.OTHER);
            reached.add(step);
        }
        for (var stop : ReviewStopReason.values()) {
            assertThat(McpItemTestCodes.step(stop.name())).as(stop.name()).isEqualTo(McpItemTestCodes.step(stop));
        }

        assertThat(reached).isEqualTo(EnumSet.complementOf(EnumSet.of(McpItemTestCodes.Step.OTHER)));
    }

    @Test
    void shouldTakeTheNextStepFromTheWithheldReasonBeforeTheStopReasonAndGiveNoneWithAnOutcome() {
        assertThat(McpItemTestCodes.nextStep(false, ReviewWithholdings.CHECKS_PENDING, ReviewStopReason.TIMED_OUT))
                .isEqualTo("WAIT_FOR_CHECKS");
        assertThat(McpItemTestCodes.nextStep(false, "WORKFLOW_FAILED", ReviewStopReason.EXECUTION_FAILED))
                .isEqualTo("FIX_WORKFLOW");
        assertThat(McpItemTestCodes.nextStep(false, null, ReviewStopReason.CANCELLED))
                .isEqualTo("CANCELLED");
        assertThat(McpItemTestCodes.nextStep(true, ReviewWithholdings.CHECKS_PENDING, ReviewStopReason.TIMED_OUT))
                .isNull();
        assertThat(McpItemTestCodes.nextStep(false, null, null)).isNull();
    }

    private static List<@Nullable String> values(String field) {
        var values = new ArrayList<@Nullable String>();
        PROPERTIES
                .path(field)
                .path("enum")
                .valueStream()
                .forEach(value -> values.add(value.isNull() ? null : value.asString()));
        return values;
    }

    private static List<String> describedCodes(String field) {
        var matcher = DESCRIBED_CODE.matcher(
                PROPERTIES.path(field).path("description").asString());
        var codes = new ArrayList<String>();
        while (matcher.find()) codes.add(matcher.group(1));
        return codes;
    }

    private static List<String> codes(String text) {
        return Pattern.compile("\\b[A-Z][A-Z_]+\\b")
                .matcher(text)
                .results()
                .map(match -> match.group())
                .toList();
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }

    private static List<@Nullable String> withNull(List<String> codes) {
        var values = new ArrayList<@Nullable String>(codes);
        values.add(null);
        return values;
    }

    /** Every reason constant of {@link ReviewWithholdings}, as a membership stores it. */
    private static List<String> withholdingConstants() {
        return Arrays.stream(ReviewWithholdings.class.getFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()) && field.getType() == String.class)
                .map(field -> {
                    try {
                        return (String) field.get(null);
                    } catch (IllegalAccessException unreadable) {
                        throw new IllegalStateException(unreadable);
                    }
                })
                .toList();
    }
}
