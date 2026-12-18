package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** One copy on the work has one set of controls: which practice-page cards read it (CARD-COMMANDS § 2). */
@Tag("unit")
class FeedbackCopyWalkTest {

    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    private final UUID first = UUID.randomUUID();
    private final UUID later = UUID.randomUUID();
    private final Feedback copy = onWork(later);

    @Test
    void shouldLeaveTheCopyThatALaterReviewEditedToTheCardsOfThatReview() {
        var earlier = page(first, FeedbackState.DELIVERED, AT);
        var newest = page(later, FeedbackState.DELIVERED, AT.plusSeconds(60));
        var sibling = page(later, FeedbackState.READY, AT.plusSeconds(60));

        var readers = FeedbackCopyWalk.readers(
                List.of(earlier, newest, sibling),
                Map.of(earlier.getId(), copy, newest.getId(), copy, sibling.getId(), copy));

        assertThat(readers.reading()).containsExactlyInAnyOrder(newest.getId(), sibling.getId());
        assertThat(readers.updatedLater()).containsExactly(earlier.getId());
    }

    @Test
    void shouldLeaveTheCopyToTheNewestReviewWhenItsOwnReviewHasNoCurrentCard() {
        var oldest = page(UUID.randomUUID(), FeedbackState.DELIVERED, AT);
        var earlier = page(first, FeedbackState.DELIVERED, AT.plusSeconds(60));

        var readers =
                FeedbackCopyWalk.readers(List.of(oldest, earlier), Map.of(oldest.getId(), copy, earlier.getId(), copy));

        assertThat(readers.reading()).containsExactly(earlier.getId());
        assertThat(readers.updatedLater()).containsExactly(oldest.getId());
    }

    @Test
    void shouldGiveAReplacedCardNoCopyThatACurrentCardReads() {
        var replaced = page(first, FeedbackState.REPLACED, AT);
        var current = page(later, FeedbackState.DELIVERED, AT.plusSeconds(60));

        var readers = FeedbackCopyWalk.readers(
                List.of(replaced, current), Map.of(replaced.getId(), copy, current.getId(), copy));

        assertThat(readers.reading()).containsExactly(current.getId());
        assertThat(readers.updatedLater()).isEmpty();
    }

    private static Feedback page(UUID review, FeedbackState state, Instant createdAt) {
        return Feedback.builder()
                .id(UUID.randomUUID())
                .reviewId(review)
                .destination(FeedbackDestination.PRACTICE_PAGE)
                .state(state)
                .createdAt(createdAt)
                .build();
    }

    private static Feedback onWork(UUID review) {
        return Feedback.builder()
                .id(UUID.randomUUID())
                .reviewId(review)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.DELIVERED)
                .createdAt(AT)
                .build();
    }
}
