package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewSilences;
import de.tum.cit.aet.hephaestus.mentor.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** What the record of the work says when a request of a work place ends. */
class ReviewEndingsTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;
    private static final UUID REVIEW = UUID.randomUUID();
    private static final ReviewScope PLACE = new ReviewScope.WorkPlace(WORKSPACE, 3L);

    private final ReviewSilences silences = mock(ReviewSilences.class);
    private final OnWorkFeedback onWork = mock(OnWorkFeedback.class);
    private final ReviewAuthority authority = mock(ReviewAuthority.class);
    private final ReviewEndings endings = new ReviewEndings(silences, onWork, mock(ReviewKeyLock.class), authority);

    /** Otherwise "a newer review took over" would say that this one had more than nothing to say. */
    @ParameterizedTest
    @EnumSource(
            value = ReviewOutcome.class,
            names = {"NOTHING_TO_SAY", "NOT_ENABLED", "NO_LINKED_AUTHOR", "OWNER_DISMISSED"})
    void shouldNameTheNewerReviewWhateverKeptTheFeedbackBack(ReviewOutcome outcome) {
        when(onWork.superseded(WORKSPACE, REVIEW)).thenReturn(true);

        endings.requestEnded(
                request(), MentorRequest.EndReason.REVIEWED, new ReviewDecision(outcome, null, null, null));

        verify(silences).onWork(WORKSPACE, REVIEW, SilenceReason.NEWER_REVIEW);
    }

    /** Time ran out in both cases. Only a person who allows no feedback from the review makes it no failure. */
    @ParameterizedTest
    @CsvSource({"true, NOT_WRITTEN", "false, NO_FEEDBACK"})
    void shouldCallItAFailureOnlyWhileThePeopleOfTheReviewAllowFeedback(boolean allowed, SilenceReason expected) {
        when(authority.stillAllowed(PLACE, WORKSPACE, REVIEW)).thenReturn(allowed);

        endings.requestEnded(request(), MentorRequest.EndReason.DEADLINE_PASSED, null);
        endings.eventRefused(PLACE, WORKSPACE, REVIEW, MentorEvent.Reason.EXPIRED);

        verify(silences, times(2)).onWork(WORKSPACE, REVIEW, expected);
    }

    /** A stored text replaces the reason. One that was withheld at once does not, and it says itself why. */
    @ParameterizedTest
    @EnumSource(
            value = ReviewOutcome.class,
            names = {"WRITTEN", "SUBMITTED"})
    void shouldNotCallTheTextOnTheWorkAFailureWhenTheRequestFailsAfterIt(ReviewOutcome outcome) {
        when(authority.stillAllowed(PLACE, WORKSPACE, REVIEW)).thenReturn(true);

        endings.requestEnded(
                request(), MentorRequest.EndReason.ATTEMPTS_EXHAUSTED, new ReviewDecision(outcome, null, null, null));

        verify(silences).onWork(WORKSPACE, REVIEW, SilenceReason.NO_FEEDBACK);
    }

    private static MentorRequest request() {
        var request = mock(MentorRequest.class);
        when(request.getWorkspaceId()).thenReturn(WORKSPACE);
        when(request.getReviewId()).thenReturn(REVIEW);
        when(request.owner()).thenReturn(PLACE);
        return request;
    }
}
