package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ReviewContentStatesTest extends BaseUnitTest {

    @ParameterizedTest
    @CsvSource({"OPERATIONAL,SHOWN", "PERSONAL,SHOWN", "BOARD,HIDDEN"})
    void shouldHideOnlyABoardReviewOnTheSharedPages(ReviewAudience audience, ReviewContentState expected) {
        assertThat(ReviewContentStates.of(Review.builder().audience(audience).build()))
                .isEqualTo(expected);
    }

    /** R4: hidden work keeps that it was removed, as a UTC day (ADR 0125 decision 14). */
    @Test
    void shouldGiveHiddenWorkTheUtcDayOnWhichItWasRemoved() {
        var removed = Instant.parse("2026-11-20T23:59:59.999Z");
        var item = new ItemRefDTO(
                "9",
                "design.board",
                null,
                removed,
                new ProviderReference.Visible(
                        "AVAILABLE",
                        "9",
                        "design.board",
                        ProviderReference.Origin.connection(1L, IntegrationKind.FIGMA, null),
                        new ProviderReference.Noun("work", "work"),
                        "A board",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));

        assertThat(ReviewContentStates.withheld(item).removedAt()).isEqualTo(Instant.parse("2026-11-20T00:00:00Z"));
        assertThat(ReviewContentStates.withheld(new ItemRefDTO(
                                "9",
                                "design.board",
                                null,
                                null,
                                new ProviderReference.Visible(
                                        "AVAILABLE",
                                        "9",
                                        "design.board",
                                        ProviderReference.Origin.connection(1L, IntegrationKind.FIGMA, null),
                                        new ProviderReference.Noun("work", "work"),
                                        "A board",
                                        null,
                                        null,
                                        null,
                                        null,
                                        null,
                                        null,
                                        null)))
                        .removedAt())
                .isNull();
        assertThat(ReviewContentStates.day(Instant.parse("2026-11-21T00:00:00Z")))
                .isEqualTo(Instant.parse("2026-11-21T00:00:00Z"));
    }
}
