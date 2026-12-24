package de.tum.cit.aet.hephaestus.reviews.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Which stored reasons staff read (ADR 0125). */
@Tag("unit")
class ReviewWithholdingsTest {

    @ParameterizedTest
    @EnumSource(CandidateRefusal.class)
    void shouldNameACandidateRefusalOnEachReviewButAPersonalOne(CandidateRefusal refusal) {
        for (var audience : ReviewAudience.values())
            assertThat(ReviewWithholdings.shownToStaff(audience, refusal.wireValue()))
                    .as(audience.name())
                    .isEqualTo(
                            audience == ReviewAudience.PERSONAL
                                    ? ReviewStopReason.RESULT_WITHHELD.name()
                                    : refusal.wireValue());
    }

    @ParameterizedTest
    @EnumSource(ReviewAudience.class)
    void shouldKeepEachOtherReasonButConsentOnEveryReview(ReviewAudience audience) {
        for (var stop : ReviewStopReason.values())
            assertThat(ReviewWithholdings.shownToStaff(audience, stop.name())).isEqualTo(stop.name());
        assertThat(ReviewWithholdings.shownToStaff(audience, ReviewWithholdings.CONSENT_WITHHELD))
                .isEqualTo(ReviewWithholdings.ROLE_UNAVAILABLE);
        assertThat(ReviewWithholdings.shownToStaff(audience, null)).isNull();
    }

    /** A practice that a review took over stays owed when that review failed. An erased person is asked for no new rows. */
    @Test
    void shouldOweAPracticeAfterAHandoverWhenTheReviewThatTookItOverFailed() {
        assertThat(ReviewWithholdings.NOT_OWED_AFTER_HANDOVER)
                .doesNotContain(
                        ReviewStopReason.NOT_RUN.name(),
                        ReviewStopReason.PREPARATION_FAILED.name(),
                        ReviewStopReason.EXECUTION_FAILED.name(),
                        ReviewStopReason.NO_SANDBOX_ROOM.name())
                .contains(
                        ReviewStopReason.PERSON_DATA_ERASED.name(),
                        ReviewStopReason.CANCELLED_BY_ADMIN.name(),
                        ReviewWithholdings.OUTSIDE_REVIEW_SCOPE);
    }
}
