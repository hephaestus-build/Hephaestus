package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.PreviousPracticePageFeedback;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeContractFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewContextResults;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PracticePageSupportReaderTest {
    private final PreviousPracticePageFeedback previous = mock(PreviousPracticePageFeedback.class);
    private final Practices practices = mock(Practices.class);
    private final FeedbackQueryRepository queries = mock(FeedbackQueryRepository.class);
    private final Instant now = Instant.parse("2026-10-14T00:00:00Z");
    private final ReviewContextResults context = mock(ReviewContextResults.class);
    private final FeedbackReviews reviews = mock(FeedbackReviews.class);
    private final PracticePageSupportReader reader =
            new PracticePageSupportReader(previous, practices, queries, context, reviews);
    private final UUID reviewId = UUID.randomUUID();

    private FeedbackReviews.SendFacts facts(ReviewOrigin origin) {
        return new FeedbackReviews.SendFacts(reviewId, ReviewStatus.COMPLETE, origin, 0, now);
    }

    private Result result(Instant recordedAt) {
        return Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(reviewId)
                .practiceId(5)
                .developerId(7L)
                .recordedAt(recordedAt)
                .evidenceVersion((short) 1)
                .outcome(ResultOutcome.NOT_MET)
                .build();
    }

    @Test
    void shouldHoldOnlySupportWhoseDistinctReviewsAreAllBackfill() {
        var first = result(now);
        var second = resultBuilder(first).id(UUID.randomUUID()).build();
        when(reviews.sendFacts(1, List.of(reviewId))).thenReturn(List.of(facts(ReviewOrigin.BACKFILL)));
        assertThat(reader.isBackfillOnly(1, List.of(first, second))).isTrue();
        when(reviews.sendFacts(1, List.of(reviewId))).thenReturn(List.of(facts(ReviewOrigin.REQUEST)));
        assertThat(reader.isBackfillOnly(1, List.of(first, second))).isFalse();
        assertThat(reader.isBackfillOnly(1, List.of())).isFalse();
    }

    @Test
    void shouldFindThePreviousCardByIdAfterThePracticeChanged() {
        var row = result(now);
        var renamed = PracticeContractFixtures.version(9, 2, "Later title", "REVIEWER");
        var stoppedAt = now.minusSeconds(60);
        var resumed = new PresentPractice(
                5,
                renamed.practiceSlug(),
                0,
                null,
                true,
                "ACTIVE",
                "scm.pull_request",
                false,
                null,
                stoppedAt,
                renamed);
        assertThat(resumed.stoppedSince(stoppedAt)).isTrue();
        assertThat(resumed.stoppedSince(stoppedAt.plusNanos(1))).isFalse();
        when(practices.practices(1, Set.of(5L))).thenReturn(Map.of(5L, resumed));
        when(previous.find(1, 7, 5L, stoppedAt, now, null)).thenReturn(Optional.empty());
        when(queries.findPageSupport(1, 7, 5, now.minus(Duration.ofDays(90)), ResultMarkKind.INCORRECT))
                .thenReturn(List.of(row));
        when(context.readAsContext(1, reviewId, List.of(row))).thenReturn(List.of(row));

        assertThat(reader.select(1, 7, 5, reviewId, now, null).evidence()).containsExactly(row);
        verify(previous).find(1, 7, 5L, stoppedAt, now, null);
    }

    @Test
    void shouldRefuseAPracticeThatIsUnknownOrADraft() {
        assertThatThrownBy(() -> reader.select(1, 7, 5, reviewId, now, null))
                .isInstanceOf(NoSuchElementException.class);
        var draft = PracticeContractFixtures.version(9, 1, "Draft", "AUTHOR");
        when(practices.practices(1, Set.of(5L)))
                .thenReturn(Map.of(5L, PracticeContractFixtures.practice(draft, false, null)));
        assertThatThrownBy(() -> reader.select(1, 7, 5, reviewId, now, null))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void shouldRejectMissingOrForeignReviewAuthorityInsteadOfInventingAnOrigin() {
        var row = result(now);
        assertThatThrownBy(() -> reader.isBackfillOnly(1, List.of(row))).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> reader.isBackfillOnly(2, List.of(row))).isInstanceOf(IllegalArgumentException.class);
    }
}
