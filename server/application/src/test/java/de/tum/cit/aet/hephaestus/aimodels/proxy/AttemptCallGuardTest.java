package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewUse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class AttemptCallGuardTest extends BaseUnitTest {
    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final RunModelUsage usage = mock(RunModelUsage.class);
    private final MentorCallSources mentorCalls = mock(MentorCallSources.class);
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final AttemptCallGuard guard = new AttemptCallGuard(CallOwnerFixtures.owners(MentorCallFixtures.calls(
            mentorCalls,
            mock(MentorDispatchFence.class),
            mock(RunModelRoutes.class),
            mock(RunModelAdmission.class),
            mock(BoardReviewUse.class),
            reviews,
            usage)));

    private void ordinaryReview() {
        when(reviews.find(1, job.getReviewId()))
                .thenReturn(Optional.of(
                        RuntimeReviewTestData.review(ReviewKind.ITEM, RuntimeReviewTestData.assignment(null, null))));
    }

    private static final UUID MENTOR_ATTEMPT = UUID.fromString("2d0b4f8e-5a3c-4f3b-9a51-0c7d6e9f1b22");

    /** A mentor attempt's call at lease epoch 2, billed to the attempt in workspace 1. */
    private ProxyRouting mentorRoute() {
        return new ProxyRouting(
                "mentor-attempt:" + MENTOR_ATTEMPT,
                "openai-completions",
                "",
                UsageFundingSource.WORKSPACE,
                1L,
                1L,
                1L,
                new ProxyRouting.BilledAttempt(UsageSourceType.MENTOR_ATTEMPT, MENTOR_ATTEMPT, 2, null, 1L),
                Instant.now().plusSeconds(60),
                100L);
    }

    /** The attempt answers this test's board review, in the call's workspace. */
    private void mentorAnswers(long workspace, long callsAtEpoch) {
        when(mentorCalls.source(MENTOR_ATTEMPT, 2))
                .thenReturn(Optional.of(new MentorCallSources.Source(workspace, 70L, job.getReviewId())));
        lenient().when(usage.mentorAttemptCalls(1L, MENTOR_ATTEMPT, 2)).thenReturn(callsAtEpoch);
    }

    private void mentorRefused(HttpStatus status) {
        assertThatThrownBy(() -> guard.check(mentorRoute()))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(status));
    }

    /**
     * A mentor attempt has no review job: its call is budgeted on the review its attempt answers, and is served while
     * the epoch's calls stay within what its runner can make.
     */
    @Test
    void shouldServeAMentorCallOnItsOwnReviewWithoutAReviewJob() {
        ordinaryReview();
        mentorAnswers(1L, MentorCallFixtures.BOARD_CALLS_PER_EPOCH - 1);

        guard.check(mentorRoute());
    }

    /** A mentor call that answers no item review of its own workspace is refused before anything else. */
    @Test
    void shouldRefuseAMentorCallThatAnswersNoReviewOfItsWorkspace() {
        ordinaryReview();
        mentorAnswers(2L, 0);
        mentorRefused(HttpStatus.PAYMENT_REQUIRED);

        mentorAnswers(1L, 0);
        when(reviews.find(1, job.getReviewId())).thenReturn(Optional.empty());
        mentorRefused(HttpStatus.PAYMENT_REQUIRED);
    }

    /** A lapsed lease is left to the ownership check, which names it. */
    @Test
    void shouldLeaveALapsedMentorAttemptToTheRefusalThatNamesIt() {
        when(mentorCalls.source(MENTOR_ATTEMPT, 2)).thenReturn(Optional.empty());
        guard.check(mentorRoute());
    }

    /** A team's epoch asks at most twice, so its calls are served within twice that, and no further. */
    @Test
    void shouldHoldABoardMentorAttemptToTwiceTheCallsOfItsEpoch() {
        ordinaryReview();
        int bound = MentorCallFixtures.WORK_MARGIN * MentorCallFixtures.BOARD_CALLS_PER_EPOCH;
        mentorAnswers(1L, bound - 1);
        guard.check(mentorRoute());

        mentorAnswers(1L, bound);
        mentorRefused(HttpStatus.FORBIDDEN);
    }
}
