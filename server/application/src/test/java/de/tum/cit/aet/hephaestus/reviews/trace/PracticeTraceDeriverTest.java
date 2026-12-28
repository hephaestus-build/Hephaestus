package de.tum.cit.aet.hephaestus.reviews.trace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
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
                ReviewAudience.OPERATIONAL,
                assignment,
                null,
                List.of()));
        assertThat(Objects.requireNonNull(trace.results()).couldNotDetermine()).isZero();
        assertThat(trace.withheldReasons())
                .singleElement()
                .satisfies(r -> assertThat(r.reason()).isEqualTo("SOURCE_UNAVAILABLE"));
    }

    @Test
    void shouldNotSayThatAPersonsConsentIsMissing() {
        var assignment = ReviewPractice.builder()
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .practiceId(1)
                .status(ReviewPracticeStatus.WITHHELD)
                .reason(ReviewWithholdings.CONSENT_WITHHELD)
                .build();
        var trace = PracticeTraceDeriver.derive(new TraceInputs(
                "practice",
                DefinitionTestFixtures.definition().reviewOn(),
                DefinitionTestFixtures.definition().about(),
                true,
                FeedbackMode.AUTOMATIC,
                null,
                ReviewAudience.OPERATIONAL,
                assignment,
                null,
                List.of()));
        assertThat(trace.withheldReasons())
                .singleElement()
                .satisfies(r -> assertThat(r.reason()).isEqualTo(ReviewWithholdings.WORK_NOT_PERMITTED));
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
                audience,
                assignment,
                "quote_unverified",
                List.of()));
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
                audience,
                assignment,
                null,
                List.of()));
        assertThat(erased.withheldReasons()).isEmpty();
    }

    @Test
    void shouldSayOnlyThatAResultOfAPersonalReviewWasWithheld() {
        var assignment = ReviewPractice.builder()
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .practiceId(1)
                .status(ReviewPracticeStatus.WITHHELD)
                .reason(CandidateRefusal.PROBLEM_UNCONFIRMED.wireValue())
                .build();
        var trace = PracticeTraceDeriver.derive(new TraceInputs(
                "practice",
                DefinitionTestFixtures.definition().reviewOn(),
                DefinitionTestFixtures.definition().about(),
                true,
                FeedbackMode.AUTOMATIC,
                null,
                ReviewAudience.PERSONAL,
                assignment,
                null,
                null));
        assertThat(trace.withheldReasons())
                .singleElement()
                .satisfies(r -> assertThat(r.reason()).isEqualTo(ReviewStopReason.RESULT_WITHHELD.name()));
    }

    @Test
    void feedbackModeOffDoesNotHideARecordedVerdict() {
        var result = Result.builder().outcome(ResultOutcome.MET).build();
        var trace = PracticeTraceDeriver.derive(new TraceInputs(
                "practice",
                DefinitionTestFixtures.definition().reviewOn(),
                DefinitionTestFixtures.definition().about(),
                true,
                FeedbackMode.OFF,
                null,
                ReviewAudience.OPERATIONAL,
                null,
                null,
                List.of(result)));
        assertThat(Objects.requireNonNull(trace.results()).met()).isEqualTo(1);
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
                null,
                null,
                null,
                null));
        assertThat(trace.review()).isNull();
        assertThat(trace.results()).isNull();
    }
}
