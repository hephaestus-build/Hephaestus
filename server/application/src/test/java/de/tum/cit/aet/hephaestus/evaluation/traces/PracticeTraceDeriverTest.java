package de.tum.cit.aet.hephaestus.evaluation.traces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService.Assignment;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewPracticeStatus;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@Tag("unit")
class PracticeTraceDeriverTest {
    @Test
    void aCaptureFailureRemainsAWithheldAssignment() {
        var assignment = ReviewPractice.builder()
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .practiceId(1)
                .status(ReviewPracticeStatus.WITHHELD)
                .reason("SOURCE_UNAVAILABLE")
                .build();
        var trace = PracticeTraceDeriver.derive(new TraceInputs(
                "practice",
                DefinitionTestFixtures.definition().reviewOn(),
                DefinitionTestFixtures.definition().about(),
                true,
                FeedbackMode.AUTOMATIC,
                null,
                Assignment.of(assignment, null, List.of())));
        assertThat(Objects.requireNonNull(trace.checks()).couldNotDetermine()).isZero();
        assertThat(trace.withheldReasons())
                .singleElement()
                .satisfies(r -> assertThat(r.reason()).isEqualTo("SOURCE_UNAVAILABLE"));
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewAudience.class,
            names = {"OPERATIONAL", "BOARD"})
    void shouldGiveADonePracticeTheReasonOfItsRefusedCandidateAndNoneOnceItsMembershipIsGone(ReviewAudience audience) {
        var assignment = ReviewPractice.builder()
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .practiceId(1)
                .status(ReviewPracticeStatus.DONE)
                .build();
        var refused = PracticeTraceDeriver.derive(new TraceInputs(
                "practice",
                DefinitionTestFixtures.definition().reviewOn(),
                DefinitionTestFixtures.definition().about(),
                true,
                FeedbackMode.AUTOMATIC,
                null,
                Assignment.of(assignment, "quote_unverified", List.of())));
        assertThat(refused.withheldReasons())
                .singleElement()
                .satisfies(r -> assertThat(r.reason()).isEqualTo("quote_unverified"));
        var erased = PracticeTraceDeriver.derive(new TraceInputs(
                "practice",
                DefinitionTestFixtures.definition().reviewOn(),
                DefinitionTestFixtures.definition().about(),
                true,
                FeedbackMode.AUTOMATIC,
                null,
                Assignment.of(assignment, null, List.of())));
        assertThat(erased.withheldReasons()).isEmpty();
    }

    @Test
    void feedbackModeOffDoesNotHideARecordedVerdict() {
        var check = ReviewCheck.builder().outcome(CheckOutcome.MET).build();
        var trace = PracticeTraceDeriver.derive(new TraceInputs(
                "practice",
                DefinitionTestFixtures.definition().reviewOn(),
                DefinitionTestFixtures.definition().about(),
                true,
                FeedbackMode.OFF,
                null,
                Assignment.of(
                        ReviewPractice.builder()
                                .status(ReviewPracticeStatus.DONE)
                                .build(),
                        null,
                        List.of(check))));
        assertThat(Objects.requireNonNull(trace.checks()).met()).isEqualTo(1);
        assertThat(trace.feedbackMode()).isEqualTo(FeedbackMode.OFF);
        assertThat(trace.withheldReasons()).isEmpty();
    }

    @Test
    void aPracticeWithNoReviewHasNoFabricatedOutcome() {
        var trace = PracticeTraceDeriver.derive(new TraceInputs(
                "practice",
                DefinitionTestFixtures.definition().reviewOn(),
                DefinitionTestFixtures.definition().about(),
                true,
                FeedbackMode.AUTOMATIC,
                null,
                null));
        assertThat(trace.review()).isNull();
        assertThat(trace.checks()).isNull();
    }
}
