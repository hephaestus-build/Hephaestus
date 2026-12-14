package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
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
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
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
 * The runner's work and practice-page outcomes (RV3 § 3, V20 and V21, personal scope): which code each answer commits,
 * that a refused package is committed as its reason, and that a passing refusal commits nothing.
 */
@Tag("unit")
class MentorReviewRunnerTest {
    private static final long ACCOUNT = 7L;
    private static final long WORKSPACE = 3L;
    private static final UUID REVIEW = UUID.fromString("8a3f0f4c-7d0e-4c55-9d43-1b2d9f2f4a10");
    private static final UUID JOB = UUID.fromString("0f8b5d0e-4b9e-4a43-8f60-6c1f2b0e9a21");
    private static final FrozenRoute ROUTE = FrozenRoute.workspace(WORKSPACE, 11L, 12L);
    private static final WorkPlaceCompositions.Prompt PROMPT = new WorkPlaceCompositions.Prompt(
            "system", "input", "check_package", "Check the draft", "{}", "digest", "[]", null);
    private static final PracticePageCompositions.Prompt PAGE =
            new PracticePageCompositions.Prompt("page system", "page input", "write_practice_page", "Decide", "{}");

    private final MentorAttempts attempts = mock(MentorAttempts.class);
    private final MentorReviewRepository reviews = mock(MentorReviewRepository.class);
    private final MentorReviewIntakePass intake = mock(MentorReviewIntakePass.class);
    private final WorkPlaceCompositions workPlaces = mock(WorkPlaceCompositions.class);
    private final PracticePageCompositions pages = mock(PracticePageCompositions.class);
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
            pages,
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
        when(workPlaces.prompt(any())).thenReturn(Optional.of(PROMPT));
        when(attempts.commit(any(), any()))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
    }

    /** V20 (work): checked feedback is committed as submitted, named for the mentor's model, on the frozen route. */
    @Test
    void shouldSubmitTheCheckedFeedbackComposedByTheMentorsModel() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{\"ok\":true}", "mentor-model"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft("sealed-job-model"))));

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
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(withheld)));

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
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));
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
     * ADR 0160 item 6: after the work place's call, the runner asks once more for the person's practice page, in the
     * person's scope on the same route, and commits both outcomes with their feedback. The work place's call is made
     * before the page's session is even read, so nothing of the page can reach it.
     */
    @Test
    void shouldAskForThePracticePageAfterTheWorkPlaceAndCommitBoth() {
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(PAGE));
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "mentor-model"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));
        when(pages.call(any(), eq(ACCOUNT), eq(PAGE), eq("write_practice_page"), eq("{}")))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("page", List.of(page(FeedbackState.READY))));

        assertThat(runner.run(ACCOUNT)).isOne();

        var order = inOrder(calls, workPlaces, pages);
        var asked = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        order.verify(calls).ask(asked.capture());
        order.verify(workPlaces).call(any(), any(), any(), any(), any());
        order.verify(pages).prompt(any(), eq(ACCOUNT));
        order.verify(calls).ask(asked.capture());
        order.verify(pages).call(any(), eq(ACCOUNT), eq(PAGE), any(), any());
        assertThat(asked.getAllValues().getFirst().prompt()).isEqualTo(PROMPT);
        assertThat(asked.getAllValues().getLast().prompt()).isEqualTo(PAGE);
        assertThat(asked.getAllValues().getLast().scope()).isEqualTo(new ReviewScope.Personal(ACCOUNT));
        assertThat(asked.getAllValues().getLast().route()).isEqualTo(ROUTE);
        var outcome = committed();
        assertThat(outcome.decision())
                .isEqualTo(new ReviewDecision(
                        ReviewOutcome.SUBMITTED, ReviewOutcome.SUBMITTED, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(outcome.work())
                .singleElement()
                .extracting(FeedbackDraft::model)
                .isEqualTo("mentor-model");
        assertThat(outcome.page())
                .singleElement()
                .extracting(FeedbackDraft::model)
                .isEqualTo("mentor-model");
    }

    /** The page's outcome codes: a withholding answer, a refused check, no tool call, or no session at all. */
    @Test
    void shouldCommitEachPageSilenceWithItsReason() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of()));
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(PAGE));
        when(pages.call(any(), anyLong(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("page", List.of(page(FeedbackState.WITHHELD))))
                .thenReturn(new WorkPlaceCompositions.Check.Refused(List.of("no decision")));

        runner.run(ACCOUNT);
        var quiet = committed();
        assertThat(quiet.decision().advice()).isEqualTo(ReviewOutcome.NOTHING_TO_SAY);
        assertThat(quiet.page())
                .singleElement()
                .extracting(FeedbackDraft::state)
                .isEqualTo(FeedbackState.WITHHELD);
        runner.run(ACCOUNT);
        assertThat(committed().decision().advice()).isEqualTo(ReviewOutcome.CHECK_REFUSED);
        assertThat(committed().page()).isEmpty();
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.NoCall());
        runner.run(ACCOUNT);
        assertThat(committed().decision().advice()).isEqualTo(ReviewOutcome.ANSWER_INVALID);
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.empty());
        runner.run(ACCOUNT);
        assertThat(committed().decision().advice()).isNull();
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.NOTHING_TO_SAY);
    }

    /** V21 (page): a page package that preparation refused is committed again as its reason; the work keeps its own. */
    @Test
    void shouldKeepTheWorkFeedbackWhenThePagePackageIsRefused() {
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(PAGE));
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        var work = draft(null);
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(work)));
        when(pages.call(any(), anyLong(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("page", List.of(page(FeedbackState.READY))));
        when(attempts.commit(any(), any()))
                .thenThrow(new ReviewKindRules.PageRefused(new OnWorkFeedback.Refused(
                        OnWorkFeedback.Reason.RECIPIENT_UNAVAILABLE, "refused", new IllegalStateException())))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(runner.run(ACCOUNT)).isOne();

        var outcomes = ArgumentCaptor.forClass(Outcome.class);
        verify(attempts, times(2)).commit(eq(lease), outcomes.capture());
        var last = (Outcome.Reviewed) outcomes.getAllValues().getLast();
        assertThat(last.decision())
                .isEqualTo(new ReviewDecision(
                        ReviewOutcome.SUBMITTED, ReviewOutcome.OWNER_UNAVAILABLE, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(last.work()).singleElement().extracting(FeedbackDraft::id).isEqualTo(work.id());
        assertThat(last.page()).isEmpty();
        assertThat(settled(ReviewOutcome.SUBMITTED)).isOne();
    }

    /**
     * A refusal of the page's call that concerns the whole attempt ends it, as a refusal of the work's call does: the
     * person's AI choice, the authority, the route, the guard's refusal or a lost lease.
     */
    @ParameterizedTest
    @CsvSource({
        "AI_CHOICE, CONSENT_CHANGED",
        "TEAM_AI_NOT_PERMITTED, AUTHORIZATION_CHANGED",
        "AUTHORITY_CHANGED, AUTHORIZATION_CHANGED",
        "REVIEW_UNAVAILABLE, AUTHORIZATION_CHANGED",
        "ROUTE_CHANGED, NOT_ADMITTED",
        "ATTEMPT_ENDED, STALE_ATTEMPT"
    })
    void shouldEndTheAttemptWhenThePageCallIsRefusedForTheWholeAttempt(String reason, Refusal refusal) {
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(PAGE));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Refused(reason, true));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));

        runner.run(ACCOUNT);

        verify(attempts).commit(lease, new Outcome.Failed(refusal));
        verify(pages, never()).call(any(), anyLong(), any(), any(), any());
    }

    /**
     * ADR 0160 item 6: no private signal decides whether the feedback on the work is released. A page call refused for
     * the budget, its time, the gateway's capacity or the provider still commits the work's checked feedback on this
     * claim. The page's outcome and the counter both say why its feedback is missing. The page's call ends before the
     * lease does, so the commit has time.
     */
    @ParameterizedTest
    @CsvSource({
        "BUDGET, true, LIMIT_REACHED",
        "BUDGET_HELD, false, LIMIT_REACHED",
        "WORK_SPENT, true, LIMIT_REACHED",
        "WORK_TIME, true, TIMED_OUT",
        "STATUS_408, false, TIMED_OUT",
        "STATUS_504, false, TIMED_OUT",
        "CAPACITY, false, NO_CAPACITY",
        "CALLS_IN_FLIGHT, false, NO_CAPACITY",
        "CONTEXT_BUSY, false, NO_CAPACITY",
        "STATUS_429, false, NO_CAPACITY",
        "STATUS_413, true, TOO_LONG",
        "RESPONSE_TOO_LARGE, false, TOO_LONG",
        "RESPONSE_UNREADABLE, false, PROVIDER_UNAVAILABLE",
        "STATUS_400, true, PROVIDER_UNAVAILABLE",
        "STATUS_502, false, PROVIDER_UNAVAILABLE"
    })
    void shouldCommitTheWorkWhenOnlyThePageCallIsRefused(String reason, boolean ended, ReviewOutcome page) {
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(PAGE));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Refused(reason, ended));
        var work = draft(null);
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(work)));

        assertThat(runner.run(ACCOUNT)).isOne();

        var asked = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        verify(calls, times(2)).ask(asked.capture());
        assertThat(asked.getAllValues().getFirst().deadline()).isEqualTo(lease.leasedUntil());
        assertThat(asked.getAllValues().getLast().deadline())
                .isEqualTo(lease.leasedUntil().minus(MentorReviewRunner.COMMIT_MARGIN));
        var outcome = committed();
        assertThat(outcome.decision())
                .isEqualTo(new ReviewDecision(ReviewOutcome.SUBMITTED, page, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(outcome.work()).singleElement().extracting(FeedbackDraft::id).isEqualTo(work.id());
        assertThat(outcome.page()).isEmpty();
        assertThat(meters.get(MentorMetrics.REVIEW_CALL_REFUSED)
                        .tag("refusal", "page_" + page.name().toLowerCase(Locale.ROOT))
                        .counter()
                        .count())
                .isOne();
    }

    /**
     * With no work call there is no feedback to keep: a passing refusal of the page's call commits nothing, so a later
     * claim asks again, and a final one ends the attempt with its reason.
     */
    @Test
    void shouldTreatARefusedPageCallAsTheAttemptsOwnWhenTheWorkMadeNoCall() {
        when(workPlaces.prompt(any())).thenReturn(Optional.empty());
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(PAGE));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Refused("CAPACITY", false))
                .thenReturn(new ReviewModelCalls.Answer.Refused("BUDGET", true));

        assertThat(runner.run(ACCOUNT)).isZero();
        verify(attempts, never()).commit(any(), any());

        runner.run(ACCOUNT);
        verify(attempts).commit(lease, new Outcome.Failed(Refusal.LIMITS_CHANGED));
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
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of()));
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
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of()))
                .thenReturn(new WorkPlaceCompositions.Check.Refused(List.of("no support")));

        runner.run(ACCOUNT);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.NOTHING_TO_SAY);
        runner.run(ACCOUNT);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.CHECK_REFUSED);
        runner.run(ACCOUNT);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.ANSWER_INVALID);
    }

    /**
     * V21 (work): an expired handoff, or a refused copy authority, gives no session, and no model is called when the
     * person's page has nothing to write either.
     */
    @Test
    void shouldCommitAnExpiredHandoffWithoutCallingTheModel() {
        when(workPlaces.prompt(any())).thenReturn(Optional.empty());

        runner.run(ACCOUNT);

        verifyNoInteractions(calls);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.HANDOFF_EXPIRED);
    }

    /**
     * A review with no handoff, such as one in a workspace whose work copy is off, still writes the person's practice
     * page: the work stays silent, and only the page's call is made.
     */
    @Test
    void shouldWriteThePracticePageWhenTheWorkHasNoHandoff() {
        when(workPlaces.prompt(any())).thenReturn(Optional.empty());
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(PAGE));
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "mentor-model"));
        when(pages.call(any(), eq(ACCOUNT), eq(PAGE), eq("write_practice_page"), eq("{}")))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("page", List.of(page(FeedbackState.READY))));

        assertThat(runner.run(ACCOUNT)).isOne();

        var asked = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        verify(calls).ask(asked.capture());
        assertThat(asked.getValue().prompt()).isEqualTo(PAGE);
        verify(workPlaces, never()).call(any(), any(), any(), any(), any());
        var outcome = committed();
        assertThat(outcome.decision())
                .isEqualTo(new ReviewDecision(
                        ReviewOutcome.HANDOFF_EXPIRED, ReviewOutcome.SUBMITTED, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(outcome.work()).isEmpty();
        assertThat(outcome.page())
                .singleElement()
                .extracting(FeedbackDraft::model)
                .isEqualTo("mentor-model");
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
     * A final refusal ends the attempt as R2 § 2.3 maps it, so its request settles on this claim: a spent budget or
     * epoch as a limit, a review that the guard no longer admits as a changed authorization, a provider's client error
     * as the provider's. A passing refusal, such as the provider's or the pool's, commits nothing, so a later claim
     * calls again. Each refusal is counted by what it became, except the guard's, which keeps its own value.
     */
    @ParameterizedTest
    @CsvSource({
        "AI_CHOICE, true, CONSENT_CHANGED, consent_changed",
        "TEAM_AI_NOT_PERMITTED, true, AUTHORIZATION_CHANGED, authorization_changed",
        "AUTHORITY_CHANGED, true, AUTHORIZATION_CHANGED, authorization_changed",
        "ROUTE_CHANGED, true, NOT_ADMITTED, not_admitted",
        "BUDGET, true, LIMITS_CHANGED, limits_changed",
        "REVIEW_UNAVAILABLE, true, AUTHORIZATION_CHANGED, review_unavailable",
        "WORK_SPENT, true, LIMITS_CHANGED, limits_changed",
        "STATUS_400, true, PROVIDER_UNAVAILABLE, provider_unavailable",
        "ATTEMPT_ENDED, true, STALE_ATTEMPT, stale_attempt",
        "WORK_TIME, true, STALE_ATTEMPT, stale_attempt",
        "CAPACITY, false, , passing",
        "BUDGET_HELD, false, , passing",
        "STATUS_502, false, , passing"
    })
    void shouldEndTheAttemptOnlyForARefusalThatEndedIt(
            String reason, boolean ended, @Nullable Refusal refusal, String tag) {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Refused(reason, ended));

        runner.run(ACCOUNT);

        if (refusal == null) verify(attempts, never()).commit(any(), any());
        else verify(attempts).commit(lease, new Outcome.Failed(refusal));
        assertThat(meters.get(MentorMetrics.REVIEW_CALL_REFUSED)
                        .tag("refusal", tag)
                        .counter()
                        .count())
                .isOne();
    }

    /** Each value of the refusal counter reads 0 from start, so its alert has a series before the first refusal. */
    @Test
    void shouldRegisterEveryRefusalAtZeroWhenItStarts() {
        runner.registerRefusals();

        var tags = new TreeSet<String>();
        for (var counter : meters.find(MentorMetrics.REVIEW_CALL_REFUSED).counters()) {
            assertThat(counter.count()).isZero();
            tags.add(Objects.requireNonNull(counter.getId().getTag("refusal")));
        }
        assertThat(tags)
                .containsExactlyInAnyOrder(
                        "passing",
                        "consent_changed",
                        "authorization_changed",
                        "not_admitted",
                        "limits_changed",
                        "stale_attempt",
                        "provider_unavailable",
                        "review_unavailable",
                        "page_limit_reached",
                        "page_timed_out",
                        "page_no_capacity",
                        "page_too_long",
                        "page_provider_unavailable");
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
                pages,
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

    private static FeedbackDraft page(FeedbackState state) {
        return new FeedbackDraft(
                UUID.randomUUID(),
                WORKSPACE,
                REVIEW,
                5L,
                ACCOUNT,
                FeedbackDestination.PRACTICE_PAGE,
                state,
                state == FeedbackState.WITHHELD ? FeedbackStopReason.COMPOSER_WITHHELD : null,
                null,
                List.of(),
                List.of(),
                Map.of(),
                null,
                null,
                null);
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
