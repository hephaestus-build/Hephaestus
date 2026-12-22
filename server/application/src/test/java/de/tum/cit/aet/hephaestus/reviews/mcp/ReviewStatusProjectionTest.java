package de.tum.cit.aet.hephaestus.reviews.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.spi.PracticeEditedIn;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewItemCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewResultCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewStatusProjectionTest {

    /** A done practice whose candidate admission refused gives the refusal as its code, never as UNKNOWN. */
    @Test
    void shouldGiveADonePracticeTheCodeOfItsRefusedCandidate() {
        assertThat(ReviewStatusProjection.of(practice(ReviewPracticeStatus.DONE, "quote_unverified")))
                .isEqualTo(new ReviewStatusProjection("slug", "DONE", "QUOTE_UNVERIFIED"));
        assertThat(ReviewStatusProjection.of(practice(ReviewPracticeStatus.DONE, null))
                        .reasonCode())
                .isNull();
        assertThat(ReviewStatusProjection.of(practice(ReviewPracticeStatus.WITHHELD, "NOT_RUN"))
                        .reasonCode())
                .isEqualTo("NOT_RUN");
        assertThat(ReviewStatusProjection.of(practice(ReviewPracticeStatus.WITHHELD, "not a code"))
                        .reasonCode())
                .isEqualTo("UNKNOWN");
    }

    private static ReviewPracticeDTO practice(ReviewPracticeStatus status, @Nullable String reason) {
        return new ReviewPracticeDTO(
                "slug",
                "slug",
                PracticeEditedIn.HEPHAESTUS,
                "1",
                1,
                status,
                reason,
                new ReviewItemCountsDTO(1, 0, 0, 1, 0),
                new ReviewResultCountsDTO(0, 0, 0, 0),
                null,
                PracticeLevel.ITEM);
    }
}
