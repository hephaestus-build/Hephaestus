package de.tum.cit.aet.hephaestus.mentor.review.board;

import static de.tum.cit.aet.hephaestus.mentor.review.board.BoardPacketFixtures.named;
import static de.tum.cit.aet.hephaestus.mentor.review.board.BoardPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.runtime.BoardAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.BoardReadHold;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorBoardAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousBoardReview;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * What board feedback may show (MENTOR-C 12-08): only practices whose feedback may appear in feedback that Hephaestus shows
 * unasked on the work. A practice that is {@code ON_REQUEST} or {@code OFF}, has no mode or delivers only in private
 * contributes nothing.
 */
@Tag("unit")
class BoardFeedbackReadTest {
    private static final Instant AT = Instant.parse("2026-12-01T09:00:00Z");
    private static final long SHOWN = 1;
    private static final long ON_REQUEST = 2;
    private static final long OFF = 3;
    private static final long UNKNOWN = 4;
    private static final long STOPPED = 5;
    private static final long PRIVATE_DELIVERY = 6;
    private static final Map<Long, FeedbackPlaces> PLACES = Map.of(
            SHOWN, FeedbackPlaces.of(FeedbackMode.AUTOMATIC),
            ON_REQUEST, FeedbackPlaces.of(FeedbackMode.ON_REQUEST),
            OFF, FeedbackPlaces.of(FeedbackMode.OFF),
            STOPPED, FeedbackPlaces.stopped(FeedbackMode.AUTOMATIC),
            PRIVATE_DELIVERY, FeedbackPlaces.of(FeedbackMode.AUTOMATIC, false));

    private final UUID version = UUID.randomUUID();

    @Test
    void shouldKeepOnlyThePracticesWhoseFeedbackAMessageOfHephaestusMayShow() {
        var shown = result(SHOWN, ResultOutcome.NOT_MET, "The route has no fallback", version, AT);
        var onRequest = result(ON_REQUEST, ResultOutcome.NOT_MET, "The labels are unclear", version, AT);
        var off = result(OFF, ResultOutcome.MET, "The scope is clear", version, AT);
        var unknown = result(UNKNOWN, ResultOutcome.MET, "The map is complete", version, AT);
        var stopped = result(STOPPED, ResultOutcome.NOT_MET, "The tests are missing", version, AT);
        var privately = result(PRIVATE_DELIVERY, ResultOutcome.NOT_MET, "The risk is not named", version, AT);
        var earlierShown = result(SHOWN, ResultOutcome.NOT_MET, "The route is unclear", UUID.randomUUID(), AT);
        var earlierOnRequest = result(ON_REQUEST, ResultOutcome.NOT_MET, "The labels", UUID.randomUUID(), AT);
        var read = new BoardFeedbackRead.Postable(
                List.of(shown, onRequest, off, unknown, stopped, privately),
                new PreviousBoardReview(UUID.randomUUID(), AT, List.of(earlierShown, earlierOnRequest)));

        var postable = BoardFeedbackRead.postable(read, PLACES, Set.of());

        assertThat(postable.results()).containsExactly(shown);
        assertThat(Objects.requireNonNull(postable.previous()).results()).containsExactly(earlierShown);
    }

    /** The resume opens the places of the practice again, but not for the review that was asked for before the stop. */
    @Test
    void shouldPostNothingOfAPracticeThatWasStoppedAndResumedSinceTheReviewWasAskedFor() {
        var shown = result(SHOWN, ResultOutcome.NOT_MET, "The route is unclear", version, AT);
        var read = new BoardFeedbackRead.Postable(List.of(shown), null);

        assertThat(BoardFeedbackRead.postable(read, PLACES, Set.of()).results()).containsExactly(shown);
        var postable = BoardFeedbackRead.postable(read, PLACES, Set.of(SHOWN));

        assertThat(postable.results()).isEmpty();
    }

    /**
     * The read asks which practices were stopped since the review was asked for. The places are open in both reads, as
     * they are after a resume, so only that answer keeps the post back.
     */
    @Test
    void shouldStaySilentWhenThePracticeWasStoppedAndResumedSinceTheReviewWasAskedFor() {
        var attempts = mock(MentorBoardAttempts.class);
        var reads = mock(SealedReviewReads.class);
        var feedbackModes = mock(FeedbackModeQuery.class);
        var stoppedPractices = mock(StoppedPractices.class);
        var board = new ReviewScope.Board(41, 70);
        var review = new SealedReviewRef(41, UUID.randomUUID(), UUID.randomUUID(), "admission");
        var lease = new BoardAttemptLease(
                board,
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                MentorAttempt.WorkClass.BACKGROUND,
                1,
                UUID.randomUUID(),
                AT.plusSeconds(300));
        when(attempts.sealedOf(lease)).thenReturn(Optional.of(review));
        when(attempts.holdForRead(lease, List.of(review.reviewId()))).thenReturn(new BoardReadHold.Held());
        when(attempts.recordBasis(eq(lease), anyList())).thenReturn(true);
        when(reads.sealedAt(41, board.boardId(), review.reviewId())).thenReturn(Optional.of(AT));
        when(reads.forBoard(41, board.boardId(), review.reviewId()))
                .thenReturn(List.of(named(
                        result(SHOWN, ResultOutcome.NOT_MET, "The route has no fallback", version, AT),
                        "Plan a fallback")));
        when(feedbackModes.effectivePlaces(41, List.of(SHOWN))).thenReturn(PLACES);
        when(stoppedPractices.ofReview(41, review.reviewId()))
                .thenReturn(Set.of())
                .thenReturn(Set.of(SHOWN));
        var read = new BoardFeedbackRead(attempts, reads, feedbackModes, stoppedPractices, new ObjectMapper());

        assertThat(read.read(lease))
                .isInstanceOfSatisfying(
                        BoardFeedbackRead.Packet.class,
                        packet -> assertThat(packet.ready().payload()).contains("Plan a fallback"));
        assertThat(read.read(lease)).isEqualTo(new BoardFeedbackRead.Silent(ReviewOutcome.NOT_ENABLED));
    }

    /** A seal whose results are all of an ON_REQUEST practice has nothing to post, so the post stays silent. */
    @Test
    void shouldPostNothingFromASealWhoseResultsAreOnlyOfAnOnRequestPractice() {
        var onRequest = result(ON_REQUEST, ResultOutcome.NOT_MET, "The labels are unclear", version, AT);
        var read = new BoardFeedbackRead.Postable(List.of(onRequest), null);

        var postable = BoardFeedbackRead.postable(read, PLACES, Set.of());

        assertThat(postable.results()).isEmpty();
        assertThat(postable.previous()).isNull();
    }

    @Test
    void shouldNameEveryPracticeThatTheReadFound() {
        var read = new BoardFeedbackRead.Postable(
                List.of(result(SHOWN, ResultOutcome.MET, "a", version, AT)),
                new PreviousBoardReview(
                        UUID.randomUUID(), AT, List.of(result(OFF, ResultOutcome.MET, "b", version, AT))));

        assertThat(read.practiceIds()).containsExactlyInAnyOrder(SHOWN, OFF);
    }
}
