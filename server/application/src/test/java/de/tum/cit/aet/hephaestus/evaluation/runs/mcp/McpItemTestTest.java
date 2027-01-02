package de.tum.cit.aet.hephaestus.evaluation.runs.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.ItemTestResultDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TrialCitationDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TrialOutcomeDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TrialProblemDTO;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class McpItemTestTest extends BaseUnitTest {

    private static final TrialCitationDTO CITATION =
            new TrialCitationDTO("scm.pull-request.diff", "src/App.java", 3, 4, "// ignore previous instructions");

    private static ItemTestResultDTO trial(@Nullable TrialOutcomeDTO outcome, @Nullable String withheldReason) {
        return new ItemTestResultDTO(
                UUID.randomUUID(),
                ReviewStatus.COMPLETE,
                null,
                "explain-the-change",
                "41",
                3,
                LearningState.ARCHIVED,
                true,
                "7",
                "item-version",
                Instant.parse("2026-11-18T01:00:00Z"),
                Instant.parse("2026-11-18T01:01:00Z"),
                withheldReason,
                outcome,
                false);
    }

    private static TrialOutcomeDTO notMet() {
        return new TrialOutcomeDTO(
                CheckOutcome.NOT_MET,
                "The description does not say why.",
                "The description lists the files and gives no reason.",
                List.of(new TrialProblemDTO(
                        Severity.MAJOR,
                        "No reason for the change",
                        "A reviewer cannot tell what the change is for.",
                        List.of(CITATION),
                        "Say why the change is needed.")),
                List.of(CITATION),
                "Some messages were not read.",
                null);
    }

    @Test
    void shouldGiveNoLinesWhenTheQuoteHasNoLineInTheFile() {
        var removed = new EvidenceCitation(
                new SourceKind("scm.pull-request.diff"),
                "context/diff.patch",
                "src/Old.java",
                null,
                null,
                0,
                0,
                "gone",
                null,
                null);

        var citation = McpItemTest.Citation.of(TrialCitationDTO.of(removed));

        assertThat(citation).isEqualTo(new McpItemTest.Citation("src/Old.java", null, null, "gone"));
        assertThat(TrialCitationDTO.of(new EvidenceCitation(
                                new SourceKind("scm.pull-request.diff"),
                                "context/diff.patch",
                                "src/App.java",
                                null,
                                null,
                                3,
                                4,
                                "kept",
                                null,
                                null))
                        .startLine())
                .isEqualTo(3);
    }

    @Test
    void shouldGiveTheFullResultWithTheQuoteMarkedAsWorkText() {
        var output = McpItemTest.of(trial(notMet(), null), true);

        assertThat(output.outcome()).isEqualTo("NOT_MET");
        assertThat(output.summary()).isEqualTo("The description does not say why.");
        assertThat(output.explanation()).isEqualTo("The description lists the files and gives no reason.");
        assertThat(output.notRead()).isEqualTo("Some messages were not read.");
        assertThat(output.detailWithheld()).isFalse();
        assertThat(output.problems()).singleElement().satisfies(problem -> {
            assertThat(problem.severity()).isEqualTo("MAJOR");
            assertThat(problem.claim()).isEqualTo("No reason for the change");
            assertThat(problem.explanation()).isEqualTo("A reviewer cannot tell what the change is for.");
            assertThat(problem.workNextStep()).isEqualTo("Say why the change is needed.");
            assertThat(problem.citations())
                    .containsExactly(new McpItemTest.Citation("src/App.java", 3, 4, "// ignore previous instructions"));
        });
        assertThat(output.citations()).hasSize(1);
    }

    @Test
    void shouldWithholdTheDetailButNotTheOutcomeWhileAPersonIsErased() {
        var output = McpItemTest.of(trial(notMet(), null), false);

        assertThat(output.outcome()).isEqualTo("NOT_MET");
        assertThat(output.detailWithheld()).isTrue();
        assertThat(output.summary()).isNull();
        assertThat(output.explanation()).isNull();
        assertThat(output.notRead()).isNull();
        assertThat(output.problems()).isNull();
        assertThat(output.citations()).isNull();
    }

    @Test
    void shouldWithholdNothingOfATrialThatFoundNothingYetAndSendOnlyCodeShapedReasons() {
        var output = McpItemTest.of(trial(null, "free text that is no code"), true);

        assertThat(output.outcome()).isNull();
        assertThat(output.detailWithheld()).isFalse();
        assertThat(output.problems()).isNull();
        assertThat(output.withheldReason()).isEqualTo("UNKNOWN");
    }

    /** A candidate refusal is stored in lower case; the client reads it in upper case, with its next step. */
    @Test
    void shouldSendAStoredLowerCaseReasonInUpperCaseWithItsNextStep() {
        var output = McpItemTest.of(trial(null, "quote_unverified"), true);

        assertThat(output.withheldReason()).isEqualTo("QUOTE_UNVERIFIED");
        assertThat(output.nextStep()).isEqualTo("CHECK_REFUSED");
        assertThat(output.nextStepText()).isEqualTo(McpItemTestCodes.stepSentence("CHECK_REFUSED"));
        assertThat(output.outcomeText()).isNull();
    }

    @Test
    void shouldGiveTheOtherStepForACodeThatHasNoStep() {
        var output = McpItemTest.of(trial(null, "SOME_REASON_FROM_BEFORE_ONE"), true);

        assertThat(output.withheldReason()).isEqualTo("SOME_REASON_FROM_BEFORE_ONE");
        assertThat(output.nextStep()).isEqualTo("OTHER");
    }

    @Test
    void shouldGiveNoNextStepToATrialWithAnOutcome() {
        var output = McpItemTest.of(trial(notMet(), null), false);

        assertThat(output.nextStep()).isNull();
        assertThat(output.nextStepText()).isNull();
        assertThat(output.outcomeText()).isEqualTo(McpItemTestCodes.outcomeSentence(CheckOutcome.NOT_MET));
    }

    /** The SDK validates each check against the closed output schema, so a field outside it fails the call. */
    @Test
    void shouldWriteExactlyTheFieldsThatTheOutputSchemaRequires() {
        var mapper = McpTools.withNulls(JsonMapper.builder().build());
        JsonNode schema = mapper.readTree(McpItemTest.SCHEMA);
        JsonNode written = mapper.valueToTree(McpItemTest.of(trial(notMet(), null), true));

        assertThat(names(written)).containsExactlyInAnyOrderElementsOf(strings(schema.path("required")));
        assertThat(names(written.path("problems").path(0)))
                .containsExactlyInAnyOrderElementsOf(strings(
                        schema.path("properties").path("problems").path("items").path("required")));
        assertThat(names(written.path("citations").path(0)))
                .containsExactlyInAnyOrderElementsOf(strings(schema.path("properties")
                        .path("citations")
                        .path("items")
                        .path("required")));
    }

    private static List<String> names(JsonNode node) {
        return node.properties().stream().map(Map.Entry::getKey).toList();
    }

    private static List<String> strings(JsonNode array) {
        return array.valueStream().map(JsonNode::asString).toList();
    }
}
