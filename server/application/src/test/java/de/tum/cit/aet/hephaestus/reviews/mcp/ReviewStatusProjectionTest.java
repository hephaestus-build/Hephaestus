package de.tum.cit.aet.hephaestus.reviews.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeStage;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewStatusProjectionTest {

    /** A done practice whose candidate admission refused gives the refusal as its code, never as UNKNOWN. */
    @Test
    void shouldGiveADonePracticeTheCodeOfItsRefusedCandidate() {
        assertThat(ReviewStatusProjection.of(practice(ReviewPracticeStage.DONE, "quote_unverified")))
                .isEqualTo(new ReviewStatusProjection("slug", "DONE", "QUOTE_UNVERIFIED", 3, 2));
        assertThat(ReviewStatusProjection.of(practice(ReviewPracticeStage.DONE, null))
                        .reasonCode())
                .isNull();
        assertThat(ReviewStatusProjection.of(practice(ReviewPracticeStage.WITHHELD, "NOT_RUN"))
                        .reasonCode())
                .isEqualTo("NOT_RUN");
        assertThat(ReviewStatusProjection.of(practice(ReviewPracticeStage.WITHHELD, "not a code"))
                        .reasonCode())
                .isEqualTo("UNKNOWN");
    }

    private static ReviewLivePracticeDTO practice(ReviewPracticeStage status, @Nullable String reason) {
        return new ReviewLivePracticeDTO("slug", "Private name", status, reason, 3, 2);
    }
}
