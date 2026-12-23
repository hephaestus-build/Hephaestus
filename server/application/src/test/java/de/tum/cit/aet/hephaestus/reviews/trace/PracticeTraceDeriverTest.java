package de.tum.cit.aet.hephaestus.reviews.trace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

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
                List.of()));
        assertThat(trace.withheldReasons())
                .singleElement()
                .satisfies(r -> assertThat(r.reason()).isEqualTo(ReviewWithholdings.ROLE_UNAVAILABLE));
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
                FeedbackMode.APPROVE_FIRST,
                null,
                null,
                null,
                null));
        assertThat(trace.review()).isNull();
        assertThat(trace.results()).isNull();
    }
}
