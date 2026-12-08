package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkFeedback;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The runner's work outcomes (RV3 § 3, V20 and V21 for the work, personal scope): which code each answer commits, that
 * a refused package is committed as its reason, and that a passing refusal commits nothing.
 */
@Tag("unit")
class MentorReviewRunnerTest {
    private static final long ACCOUNT = 7L;
    private static final long WORKSPACE = 3L;
    private static final UUID REVIEW = UUID.fromString("8a3f0f4c-7d0e-4c55-9d43-1b2d9f2f4a10");
    private static final UUID JOB = UUID.fromString("0f8b5d0e-4b9e-4a43-8f60-6c1f2b0e9a21");
    private static final FrozenRoute ROUTE = FrozenRoute.workspace(WORKSPACE, 11L, 12L);
    private static final WorkPlaceCompositions.Prompt PROMPT = new WorkPlaceCompositions.Prompt(
            "system",
            "input",
            "check_package",
            "Check the draft",
            "{}",
            "digest",
            "[]",
            null,
            Instant.parse("2026-12-06T10:00:00Z"));

    private final MentorAttempts attempts = mock(MentorAttempts.class);
    private final MentorReviewRepository reviews = mock(MentorReviewRepository.class);
    private final MentorReviewIntakePass intake = mock(MentorReviewIntakePass.class);
    private final WorkPlaceCompositions workPlaces = mock(WorkPlaceCompositions.class);
    private final ReviewModelCalls calls = mock(ReviewModelCalls.class);
    private final OnWorkFeedback onWork = mock(OnWorkFeedback.class);
    private final TransactionTemplate transactions = new TransactionTemplate() {
        @Override
        public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    };
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MentorReviewRunner runner = new MentorReviewRunner(
            attempts,
            reviews,
            intake,
            mock(OwnerScope.class),
            transactions,
            workPlaces,
            calls,
            onWork,
            new MentorReviewProperties(true),
            meters);
    private final AttemptLease lease = new AttemptLease(
            ACCOUNT,
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            WorkClass.BACKGROUND,
            2L,
            UUID.randomUUID(),
            Instant.parse("2026-12-06T10:10:00Z"));

    @BeforeEach
    void setUp() {
        when(attempts.claim(ACCOUNT, MentorRequest.Kind.REVIEW, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(lease));
        when(attempts.prepare(lease)).thenReturn(new PrepareResult.Prepared(ROUTE, List.of()));
        var sealed = mock(MentorReviewRepository.Sealed.class);
        when(sealed.getWorkspaceId()).thenReturn(WORKSPACE);
        when(sealed.getReviewId()).thenReturn(REVIEW);
        when(sealed.getJobId()).thenReturn(JOB);
        when(sealed.getAdmissionDigest()).thenReturn("admission");
        when(reviews.sealedOf(ACCOUNT, lease.requestId())).thenReturn(Optional.of(sealed));
        when(workPlaces.prompt(any())).thenReturn(Optional.of(new WorkPlaceCompositions.Session.Open(PROMPT)));
        when(attempts.commit(any(), any()))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
    }

    /** V20 (work): checked feedback is committed as submitted, named for the mentor's model, on the frozen route. */
    @Test
    void shouldSubmitTheCheckedFeedbackComposedByTheMentorsModel() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{\"ok\":true}", "mentor-model"));
        when(workPlaces.check(any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked(List.of(draft("sealed-job-model"))));

        assertThat(runner.run(ACCOUNT)).isOne();

        var call = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        verify(calls).ask(call.capture());
        assertThat(call.getValue().route()).isEqualTo(ROUTE);
        assertThat(call.getValue().scope()).isEqualTo(new ReviewScope.Personal(ACCOUNT));
        assertThat(call.getValue().leaseEpoch()).isEqualTo(2L);
        assertThat(call.getValue().deadline()).isEqualTo(lease.leasedUntil());
        var outcome = committed();
        assertThat(outcome.decision())
                .isEqualTo(new ReviewDecision(ReviewOutcome.SUBMITTED, null, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(outcome.work())
                .singleElement()
                .extracting(FeedbackDraft::model)
                .isEqualTo("mentor-model");
    }

    /**
     * P2-2: a quiet answer withholds every result, so the real composer returns only drafts that it withheld. That is
     * the composer saying nothing: the commit records NOTHING_TO_SAY and still submits the withheld drafts.
     */
    @Test
    void shouldRecordAQuietAnswersWithheldDraftsAsNothingToSay() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "mentor-model"));
        var withheld = new FeedbackDraft(
                UUID.randomUUID(),
                WORKSPACE,
                REVIEW,
                5L,
                ACCOUNT,
                FeedbackDestination.ON_WORK,
                FeedbackState.WITHHELD,
                FeedbackStopReason.COMPOSER_WITHHELD,
                null,
                List.of(),
                List.of(),
                Map.of(),
                null,
                null,
                null);
        when(workPlaces.check(any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked(List.of(withheld)));

        runner.run(ACCOUNT);

        var outcome = committed();
        assertThat(outcome.decision().work()).isEqualTo(ReviewOutcome.NOTHING_TO_SAY);
        assertThat(outcome.work())
                .singleElement()
                .extracting(FeedbackDraft::state)
                .isEqualTo(FeedbackState.WITHHELD);
    }

    /** V21 (work): a package that preparation refused is committed again, as the refusal's work outcome. */
    @ParameterizedTest
    @CsvSource({
        "NOT_SEALED, NOT_ENABLED",
        "RECIPIENT_UNAVAILABLE, OWNER_UNAVAILABLE",
        "OTHER_CONTENT, DIGEST_CONFLICT",
        "NOT_PUBLISHABLE, GATE_REFUSED",
        "SUPERSEDED, SUPERSEDED"
    })
    void shouldCommitARefusedPackageAsItsReason(OnWorkFeedback.Reason reason, ReviewOutcome work) {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "mentor-model"));
        when(workPlaces.check(any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked(List.of(draft(null))));
        when(attempts.commit(any(), any()))
                .thenThrow(new OnWorkFeedback.Refused(reason, "refused", new IllegalStateException()))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(runner.run(ACCOUNT)).isOne();

        var outcomes = ArgumentCaptor.forClass(Outcome.class);
        verify(attempts, times(2)).commit(eq(lease), outcomes.capture());
        assertThat(outcomes.getAllValues().getLast())
                .isEqualTo(new Outcome.Reviewed(new ReviewDecision(work, null, ReviewOutcome.NO_CHECK_IN, null)));
        assertThat(settled(work)).isOne();
    }

    /**
     * Each request that the runner settles counts its work outcome once: the decision's code, or not run for a refused
     * prepare or a failed attempt. A commit that a newer holder fenced settled nothing and counts nothing.
     */
    @Test
    void shouldCountTheWorkOutcomeOfEachRequestThatItSettled() {
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Refused("AI_CHOICE", true))
                .thenReturn(new ReviewModelCalls.Answer.NoCall());
        when(workPlaces.check(any(), any(), any())).thenReturn(new WorkPlaceCompositions.Check.Checked(List.of()));
        when(attempts.commit(any(), any()))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED))
                .thenReturn(
                        new CommitResult.Settled(MentorAttempt.EndReason.CONSENT_CHANGED, MentorRequest.State.FAILED))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.FENCED, MentorRequest.State.ANSWERED));

        runner.run(ACCOUNT);
        runner.run(ACCOUNT);
        runner.run(ACCOUNT);
        when(attempts.prepare(lease))
                .thenReturn(
                        new PrepareResult.Refused(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));
        runner.run(ACCOUNT);

        assertThat(settled(ReviewOutcome.NOTHING_TO_SAY)).isOne();
        assertThat(settled(ReviewOutcome.NOT_RUN)).isEqualTo(2);
        assertThat(settled(ReviewOutcome.ANSWER_INVALID)).isZero();
    }

    /** V21 (work): the composer says nothing, its check refuses, or the model calls no tool. */
    @Test
    void shouldCommitEachSilenceWithItsReason() {
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.NoCall());
        when(workPlaces.check(any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked(List.of()))
                .thenReturn(new WorkPlaceCompositions.Check.Refused(List.of("no support")));

        runner.run(ACCOUNT);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.NOTHING_TO_SAY);
        runner.run(ACCOUNT);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.CHECK_REFUSED);
        runner.run(ACCOUNT);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.ANSWER_INVALID);
    }

    /** V21 (work): an expired handoff, or a refused copy authority, gives no session, and no model is called. */
    @Test
    void shouldCommitAnExpiredHandoffWithoutCallingTheModel() {
        when(workPlaces.prompt(any())).thenReturn(Optional.empty());

        runner.run(ACCOUNT);

        verifyNoInteractions(calls);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.HANDOFF_EXPIRED);
    }

    /**
     * V6: once a newer review of the same work has sealed, the runner commits the work outcome superseded and makes no
     * model call, so no paid call is spent on feedback that may not be posted.
     */
    @Test
    void shouldCommitASupersededReviewWithoutCallingTheModel() {
        when(onWork.superseded(WORKSPACE, REVIEW)).thenReturn(true);

        runner.run(ACCOUNT);

        verifyNoInteractions(calls);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.SUPERSEDED);
    }

    /**
     * C11: the developer answered every point the work place could raise, so its session is quiet. The commit records
     * NOTHING_TO_SAY and submits the quiet drafts as they are, and no model is called.
     */
    @Test
    void shouldCommitAQuietSessionAsNothingToSayWithoutCallingTheModel() {
        var quiet = new FeedbackDraft(
                UUID.randomUUID(),
                WORKSPACE,
                REVIEW,
                5L,
                ACCOUNT,
                FeedbackDestination.ON_WORK,
                FeedbackState.WITHHELD,
                FeedbackStopReason.COMPOSER_WITHHELD,
                null,
                List.of(),
                List.of(),
                Map.of(),
                null,
                null,
                "sealed-job-model");
        when(workPlaces.prompt(any())).thenReturn(Optional.of(new WorkPlaceCompositions.Session.Quiet(List.of(quiet))));

        assertThat(runner.run(ACCOUNT)).isOne();

        verifyNoInteractions(calls);
        verify(workPlaces, never()).check(any(), any(), any());
        var outcome = committed();
        assertThat(outcome.decision())
                .isEqualTo(new ReviewDecision(ReviewOutcome.NOTHING_TO_SAY, null, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(outcome.work()).containsExactly(quiet);
    }

    /** V6 holds for a quiet session as well: a newer review of the same work speaks for it, so nothing is submitted. */
    @Test
    void shouldCommitASupersededReviewEvenWhenItsSessionIsQuiet() {
        when(onWork.superseded(WORKSPACE, REVIEW)).thenReturn(true);
        when(workPlaces.prompt(any())).thenReturn(Optional.of(new WorkPlaceCompositions.Session.Quiet(List.of())));

        runner.run(ACCOUNT);

        verifyNoInteractions(calls);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.SUPERSEDED);
    }

    /** A refused or lost prepare reads no work place and calls no model. */
    @Test
    void shouldCallNoModelWhenThePrepareDidNotAdmitTheAttempt() {
        when(attempts.prepare(lease))
                .thenReturn(
                        new PrepareResult.Refused(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));

        assertThat(runner.run(ACCOUNT)).isZero();

        verifyNoInteractions(workPlaces, calls);
        verify(attempts, never()).commit(any(), any());
    }

    /**
     * A refusal that ended the attempt's right to call ends it as R2 § 2.3 maps it; a passing refusal, such as the
     * provider's or the pool's, commits nothing, so a later claim calls again.
     */
    @ParameterizedTest
    @CsvSource({
        "AI_CHOICE, true, CONSENT_CHANGED",
        "TEAM_AI_NOT_PERMITTED, true, AUTHORIZATION_CHANGED",
        "ROUTE_CHANGED, true, NOT_ADMITTED",
        "ATTEMPT_ENDED, true, STALE_ATTEMPT",
        "CAPACITY, false, ",
        "STATUS_502, false, "
    })
    void shouldEndTheAttemptOnlyForARefusalThatEndedIt(String reason, boolean ended, @Nullable Refusal refusal) {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Refused(reason, ended));

        runner.run(ACCOUNT);

        if (refusal == null) verify(attempts, never()).commit(any(), any());
        else verify(attempts).commit(lease, new Outcome.Failed(refusal));
    }

    /**
     * Opus P2-1: a stalled model call holds only its own account. The tick returns at once, starts no second attempt
     * of the stalled account, and starts at most {@link MentorReviewRunner#SLOTS} accounts at once, the account whose
     * request ends first leading.
     */
    @Test
    void shouldReturnAtOnceAndRunAtMostTheSlotsWhileACallStalls() throws Exception {
        var stalled = new CountDownLatch(1);
        var started = new CountDownLatch(MentorReviewRunner.SLOTS);
        when(attempts.claim(anyLong(), eq(MentorRequest.Kind.REVIEW), eq(WorkClass.BACKGROUND), eq(1), any()))
                .thenAnswer(call -> {
                    started.countDown();
                    stalled.await(10, TimeUnit.SECONDS);
                    return List.of();
                });
        when(intake.due(MentorReviewRunner.SLOTS * 4)).thenReturn(List.of(11L, 12L, 13L, 14L, 15L, 16L));
        try {
            long before = System.nanoTime();
            runner.tick();
            runner.tick();
            assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(2));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

            verify(attempts, never()).claim(eq(15L), any(), any(), anyInt(), any());
            verify(attempts, never()).claim(eq(16L), any(), any(), anyInt(), any());
            for (long account = 11; account <= 14; account++)
                verify(attempts, times(1)).claim(eq(account), any(), any(), anyInt(), any());
        } finally {
            stalled.countDown();
            runner.stop();
        }
    }

    /** 1b-1 review note: a tick whose listing fails counts it as the step run, starts nothing, and returns. */
    @Test
    void shouldCountAFailedListingAndStartNothing() {
        when(intake.due(MentorReviewRunner.SLOTS * 4)).thenThrow(new IllegalStateException("listing"));

        runner.tick();

        assertThat(meters.find(MentorMetrics.REVIEW_PASS_FAILURES)
                        .tag("step", "run")
                        .counters())
                .singleElement()
                .satisfies(counter -> assertThat(counter.count()).isEqualTo(1.0));
        verify(attempts, never()).claim(anyLong(), any(), any(), anyInt(), any());
    }

    /** The tick starts nothing while the mentor's reviews are off. */
    @Test
    void shouldStartNothingWhileTheReviewsAreOff() {
        var off = new MentorReviewRunner(
                attempts,
                reviews,
                intake,
                mock(OwnerScope.class),
                transactions,
                workPlaces,
                calls,
                onWork,
                new MentorReviewProperties(false),
                new SimpleMeterRegistry());

        off.tick();

        verifyNoInteractions(intake, reviews);
    }

    private long settled(ReviewOutcome work) {
        var counter = meters.find(MentorMetrics.REVIEW_OUTCOME)
                .tag("outcome", work.name())
                .counter();
        return counter == null ? 0 : (long) counter.count();
    }

    private Outcome.Reviewed committed() {
        var outcome = ArgumentCaptor.forClass(Outcome.class);
        verify(attempts, atLeastOnce()).commit(eq(lease), outcome.capture());
        return (Outcome.Reviewed) outcome.getValue();
    }

    private static FeedbackDraft draft(@Nullable String model) {
        return new FeedbackDraft(
                UUID.randomUUID(),
                WORKSPACE,
                REVIEW,
                5L,
                ACCOUNT,
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                null,
                "A note on the work.",
                List.of(),
                List.of(),
                Map.of(),
                null,
                null,
                model);
    }
}
