package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository.ReviewedPerson;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Later;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.May;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Never;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Why;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.EndReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.PrivateReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ReviewPermissionTest extends BaseUnitTest {
    private static final long HIDDEN = 5L;
    private static final long SHOWN = 6L;
    private static final Set<DataHandlingTier> EVERY = EnumSet.allOf(DataHandlingTier.class);

    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final ReviewMemberAiPolicy policy = mock(ReviewMemberAiPolicy.class);
    private final Members members = mock(Members.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final ReviewPermission permission =
            new ReviewPermission(jobs, assignments, policy, members, receipts, meters);

    @BeforeEach
    void anOpenReview() {
        when(jobs.findCallByRun(job.run().id(), job.run().workspaceId()))
                .thenReturn(Optional.of(RuntimeJobTestData.call(job)));
        SandboxReviewClaims.answering(policy, true);
        when(members.mayServe(any())).thenAnswer(call -> {
            Members.Work work = call.getArgument(0);
            return work.use() == ServingUse.REVIEW
                            && work.audience() instanceof Members.People(var people)
                            && people.contains(HIDDEN)
                    ? new ServingAnswer.Ended(EndReason.NOT_REVIEWED)
                    : new ServingAnswer.Go(EVERY);
        });
        reviews(false, false, ReviewAudience.PERSONAL, SHOWN);
    }

    @Test
    void shouldLeaveARefusalToTheClaimButPreventAModelCall() {
        when(assignments.caseState(job.getWorkspaceId(), job.getReviewId()))
                .thenReturn(SavedTrialInputs.State.REFUSED);
        assertThat(permission.askBeforeClaim(job.run())).isEqualTo(new May(EVERY));

        job.start(Instant.now());
        when(jobs.findCallByRun(job.run().id(), job.run().workspaceId()))
                .thenReturn(Optional.of(RuntimeJobTestData.call(job)));
        assertThat(permission.ask(job.run())).isEqualTo(new Later(WaitReason.PAUSED));
    }

    /** Nothing says any more whose words the review reads. */
    @Test
    void shouldEndAReviewWhoseWorkIsNoLongerThere() {
        when(assignments.load(anyLong(), any(), any()))
                .thenThrow(new JobPreparationException(
                        JobPreparationException.Reason.INPUT_CONTRACT_INVALID, "unavailable"));
        assertThat(permission.ask(job.run())).isEqualTo(new Never(Why.GONE, null));
    }

    @Test
    void shouldNotStartAReviewWhoseEveryPersonIsHidden() {
        reviews(false, false, ReviewAudience.PERSONAL, HIDDEN);
        assertThat(permission.ask(job.run())).isEqualTo(new Never(Why.HIDDEN, EndReason.NOT_REVIEWED));
    }

    @Test
    void shouldStartAReviewOfAHiddenPersonAndOfOneWhoIsNotOnTheModelsOfBoth() {
        reviews(false, false, ReviewAudience.PERSONAL, HIDDEN, SHOWN);
        var both = Set.of(DataHandlingTier.IN_HOUSE);
        doReturn(new ServingAnswer.Go(both))
                .when(members)
                .mayServe(argThat(work -> work.use() == ServingUse.STARTED_REVIEW));
        assertThat(permission.ask(job.run())).isEqualTo(new May(both));
    }

    @Test
    void shouldStartAReviewOfAHiddenPersonWithAnAssignmentThatNamesNobody() {
        reviews(false, false, ReviewAudience.PERSONAL, HIDDEN, null);
        assertThat(permission.ask(job.run())).isEqualTo(new May(EVERY));
    }

    @Test
    void shouldLetAStartedAPrivateAndABoardReviewOfAHiddenPersonGoOn() {
        reviews(true, false, ReviewAudience.PERSONAL, HIDDEN);
        assertThat(permission.ask(job.run())).as("started").isEqualTo(new May(EVERY));
        reviews(false, true, ReviewAudience.PERSONAL, HIDDEN);
        assertThat(permission.ask(job.run())).as("private").isEqualTo(new May(EVERY));
        reviews(false, false, ReviewAudience.BOARD, HIDDEN);
        assertThat(permission.ask(job.run())).as("board").isEqualTo(new May(EVERY));
    }

    @Test
    void shouldAllowOnlyTheModelsThatEveryRuleAllows() {
        doReturn(Set.of(DataHandlingTier.IN_HOUSE, DataHandlingTier.UNDECLARED))
                .when(policy)
                .modelsOfRequester(anyLong(), any());
        doReturn(Set.of(DataHandlingTier.IN_HOUSE, DataHandlingTier.CLOUD))
                .when(policy)
                .modelsOfPlace(any());
        assertThat(permission.ask(job.run())).isEqualTo(new May(Set.of(DataHandlingTier.IN_HOUSE)));

        doReturn(Set.of(DataHandlingTier.CLOUD)).when(policy).modelsOfPlace(any());
        assertThat(permission.ask(job.run()))
                .as("no kind of model is left, and the answer names no choice")
                .isEqualTo(new Never(Why.AI_CHOICE, null));
    }

    @Test
    void shouldNameTheReasonOfEachEnd() {
        doReturn(false).when(policy).permitsAi(anyLong(), any(), any());
        assertThat(permission.ask(job.run())).isEqualTo(new Never(Why.AI_CHOICE, null));

        doReturn(true).when(policy).refusesBoardReview(anyLong(), any());
        assertThat(permission.ask(job.run()))
                .as("the board switch hides that a person chose No AI")
                .isEqualTo(new Never(Why.BOARD_REVIEWS_OFF, EndReason.BOARD_REVIEWS_OFF));

        doReturn(true).when(policy).requesterLeft(anyLong(), any());
        assertThat(permission.ask(job.run())).isEqualTo(new Never(Why.REQUESTER_LEFT, null));

        doReturn(ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN)
                .when(policy)
                .suppressedAssignment(anyLong(), any(), any());
        assertThat(permission.ask(job.run())).isEqualTo(new Never(Why.UNATTRIBUTED, null));

        doReturn(true).when(policy).isJobHeld(job.getId());
        assertThat(permission.ask(job.run())).isEqualTo(new Never(Why.ERASED, null));

        when(jobs.findCallByRun(any(), anyLong())).thenReturn(Optional.empty());
        assertThat(permission.ask(job.run())).isEqualTo(new Never(Why.GONE, null));
    }

    @Test
    void shouldKeepAPrivateEndOfAPersonPrivate() {
        doReturn(new ServingAnswer.PrivateEnd(PrivateReason.NO_AI, Set.of(SHOWN)))
                .when(members)
                .mayServe(any());
        assertThat(permission.ask(job.run())).isEqualTo(new Never(Why.AI_CHOICE, null));
    }

    /** Such a claim records what keeps the models from the work, so that reason must not end it first. */
    @Test
    void shouldLetAClaimThatOnlyWithholdsGoOnWhileNoModelMayReadTheWork() {
        doReturn(true).when(policy).refusesBoardReview(anyLong(), any());
        assertThat(permission.askToWithhold(job.run())).as("the board switch").isEqualTo(new May(EVERY));
        doReturn(false).when(policy).permitsAi(anyLong(), any(), any());
        assertThat(permission.askToWithhold(job.run())).as("an AI choice").isEqualTo(new May(EVERY));

        aboutPeople(new ServingAnswer.PrivateEnd(PrivateReason.NO_AI, Set.of(SHOWN)));
        assertThat(permission.askToWithhold(job.run())).as("No AI").isEqualTo(new May(EVERY));
        aboutPeople(new ServingAnswer.Ended(EndReason.BOARD_REVIEWS_OFF));
        assertThat(permission.askToWithhold(job.run())).as("the board switch").isEqualTo(new May(EVERY));
    }

    @Test
    void shouldEndAClaimThatOnlyWithholdsForEveryOtherReason() {
        aboutPeople(new ServingAnswer.Ended(EndReason.PERSON_GONE));
        assertThat(permission.askToWithhold(job.run())).isEqualTo(new Never(Why.NOT_SERVED, EndReason.PERSON_GONE));

        // No AI is the first reason that the answer names, and the workspace is paused too.
        aboutPeople(new ServingAnswer.PrivateEnd(PrivateReason.NO_AI, Set.of(SHOWN)));
        doReturn(new ServingAnswer.Wait(WaitReason.PAUSED))
                .when(members)
                .mayServe(argThat(work -> work.audience() instanceof Members.Nobody));
        assertThat(permission.askToWithhold(job.run())).isEqualTo(new Later(WaitReason.PAUSED));

        doReturn(true).when(policy).isJobHeld(job.getId());
        assertThat(permission.askToWithhold(job.run())).isEqualTo(new Never(Why.ERASED, null));
    }

    @ParameterizedTest
    @EnumSource(WaitReason.class)
    void shouldWaitWhileTheAnswerCanStillChange(WaitReason reason) {
        doReturn(new ServingAnswer.Wait(reason)).when(members).mayServe(any());
        assertThat(permission.ask(job.run())).isEqualTo(new Later(reason));
    }

    /** Every other answer can change with the row that is changing now, so none of them is given. */
    @Test
    void shouldAnswerBusyBeforeEveryReasonThatTheHeldRowsDecide() {
        held();
        doReturn(new ServingAnswer.Wait(WaitReason.BUSY)).when(members).mayServeHeld(any());
        doReturn(true).when(policy).refusesBoardReview(anyLong(), any());
        doReturn(false).when(policy).permitsAi(anyLong(), any(), any());
        assertThat(permission.askHeld(job.run())).isEqualTo(new Later(WaitReason.BUSY));
    }

    @Test
    void shouldAnswerBusyWhileAnotherTransactionHoldsTheFenceOrTheJob() {
        assertThat(permission.askHeld(job.run())).as("the copy fence").isEqualTo(new Later(WaitReason.BUSY));

        held();
        when(jobs.shareByRunOrSkip(any(), anyLong())).thenReturn(Optional.empty());
        when(jobs.findIdByRun(any(), anyLong())).thenReturn(Optional.of(job.getId()));
        assertThat(permission.askHeld(job.run())).as("the job").isEqualTo(new Later(WaitReason.BUSY));

        verifyNoInteractions(members);
        assertThat(meters.get(PracticeMetrics.REVIEW_PERMISSION)
                        .tags("form", "held", "answer", "busy")
                        .timer()
                        .count())
                .isEqualTo(2);
    }

    @Test
    void shouldReadTheErasureOfTheHeldFormInTheCallersTransaction() {
        held();
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(EVERY));
        assertThat(permission.askHeld(job.run())).isEqualTo(new May(EVERY));
        verify(policy, never()).isJobHeld(any());

        doReturn(true).when(policy).isJobHeldInSnapshot(job.getId());
        assertThat(permission.askHeld(job.run())).isEqualTo(new Never(Why.ERASED, null));
    }

    /** Whatever kept the claim from the board switch, no connection or no answer, it is no refusal. */
    @Test
    void shouldTellAClaimThatTheBoardSwitchCouldNotBeRead() {
        doThrow(new IllegalStateException("no connection")).when(policy).refusesBoardReview(anyLong(), any());
        assertThatThrownBy(() -> permission.askBeforeClaim(job.run()))
                .isInstanceOf(ReviewMemberAiPolicy.BoardSwitchUnreadable.class);
        assertThat(meters.get(PracticeMetrics.REVIEW_PERMISSION)
                        .tags("form", "plain", "answer", "failed")
                        .timer()
                        .count())
                .isOne();
    }

    /** Answers {@code answer} for the people of the review, and a go for work about nobody. */
    private void aboutPeople(ServingAnswer answer) {
        doReturn(answer).when(members).mayServe(argThat(work -> !(work.audience() instanceof Members.Nobody)));
    }

    private void held() {
        when(receipts.tryHoldCopyAdmission()).thenReturn(true);
        when(jobs.shareParentByRunOrSkip(any(), anyLong())).thenReturn(Optional.of(job.getReviewId()));
        when(jobs.shareByRunOrSkip(any(), anyLong())).thenReturn(Optional.of(job.getId()));
    }

    /** @param people the person of each assignment, or null for one that names nobody */
    private void reviews(boolean started, boolean privateReview, ReviewAudience audience, @Nullable Long... people) {
        List<ReviewedPerson> rows = Arrays.stream(people)
                .<ReviewedPerson>map(person -> new Row(started, privateReview, audience, person))
                .toList();
        when(jobs.findReviewedPeople(job.run().id(), job.run().workspaceId())).thenReturn(rows);
    }

    private record Row(
            boolean started,
            boolean privateReview,
            ReviewAudience audience,
            @Nullable Long person) implements ReviewedPerson {
        @Override
        public Instant getRequestedAt() {
            return Instant.EPOCH;
        }

        @Override
        public ReviewAudience getAudience() {
            return audience;
        }

        @Override
        public @Nullable Long getAccountId() {
            return person;
        }

        @Override
        public boolean getStarted() {
            return started;
        }

        @Override
        public boolean getBoardReview() {
            return privateReview;
        }
    }
}
