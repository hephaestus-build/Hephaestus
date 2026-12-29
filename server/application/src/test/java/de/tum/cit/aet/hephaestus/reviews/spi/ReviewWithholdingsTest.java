package de.tum.cit.aet.hephaestus.reviews.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import org.junit.jupiter.api.Tag;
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
                .isEqualTo(ReviewWithholdings.WORK_NOT_PERMITTED);
        assertThat(ReviewWithholdings.shownToStaff(audience, null)).isNull();
    }
}
