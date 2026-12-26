package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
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
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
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
    private static final FrozenRoute ROUTE = FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 12L);
    private static final List<PersonCopyIdentity> COPIED =
            List.of(new PersonCopyIdentity("GITHUB", "https://github.com", "42", null));
    private static final WorkPlaceCompositions.Prompt PROMPT = new WorkPlaceCompositions.Prompt(
            "system",
            "input",
            "check_package",
            "Check the draft",
            "{}",
            "digest",
            "[]",
            null,
            null,
            Instant.parse("2026-12-06T10:00:00Z"));
    private static final PracticePageCompositions.Prompt PAGE = new PracticePageCompositions.Prompt(
            "page system", "page input", "write_practice_page", "Decide", "{}", Instant.parse("2026-12-06T10:00:00Z"));

    private final MentorAttempts attempts = mock(MentorAttempts.class);
    private final MentorWorkPlaceAttempts places = mock(MentorWorkPlaceAttempts.class);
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
    private final MentorTeamAttempts teamAttempts = mock(MentorTeamAttempts.class);
    private final TeamReviewWork teamWork = mock(TeamReviewWork.class);
    private final TeamQuestionWork questionWork = mock(TeamQuestionWork.class);
    private final MentorReviewRunner runner = new MentorReviewRunner(
            attempts,
            places,
            intake,
            transactions,
            workPlaces,
            new ReviewSessions(calls, pages),
            onWork,
            new MentorReviewProperties(true),
            meters,
            teamAttempts,
            teamWork,
            questionWork);
    private AttemptLease lease = lease(false);

    @BeforeEach
    void setUp() {
        claimed(false);
        when(workPlaces.prompt(any())).thenReturn(Optional.of(new WorkPlaceCompositions.Session.Open(PROMPT)));
        when(attempts.commit(any(), any()))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        when(attempts.keepWork(any(), any())).thenReturn(new CommitResult.WorkKept());
    }

    private static AttemptLease lease(boolean last) {
        return new AttemptLease(
                ACCOUNT,
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                WorkClass.BACKGROUND,
                2L,
                UUID.randomUUID(),
                Instant.parse("2026-12-06T10:10:00Z"),
                last);
    }

    /** The person's one due review is claimed, for the last time when {@code last}. */
    private void claimed(boolean last) {
        lease = lease(last);
        when(attempts.claim(ACCOUNT, MentorRequest.Kind.REVIEW, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(lease));
        when(attempts.prepare(lease)).thenReturn(new PrepareResult.Prepared(ROUTE, List.of()));
        when(intake.sealed(lease)).thenReturn(Optional.of(new SealedReviewRef(WORKSPACE, REVIEW, JOB, "admission")));
    }

    @Test
    void shouldKeepTheCheckedEditWhenRecordingTheMentorsModel() {
        var edit = new FeedbackDraft.Edit(UUID.randomUUID(), "draft");
        var correction = draft("sealed-job-model").withEdit(edit);
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "mentor-model"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(correction)));

        assertThat(runner.run(ACCOUNT)).isOne();

        assertThat(kept().work()).singleElement().satisfies(draft -> {
            assertThat(draft.edit()).isEqualTo(edit);
            assertThat(draft.model()).isEqualTo("mentor-model");
            assertThat(draft.copiedPeople()).isEqualTo(COPIED);
        });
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
        assertThat(call.getValue().deadline()).isEqualTo(lease.leasedUntil().minus(MentorReviewRunner.COMMIT_MARGIN));
        var outcome = kept();
        assertThat(outcome.decision())
                .isEqualTo(new ReviewDecision(ReviewOutcome.SUBMITTED, null, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(outcome.work()).singleElement().satisfies(draft -> {
            assertThat(draft.model()).isEqualTo("mentor-model");
            assertThat(draft.copiedPeople()).isEqualTo(COPIED);
        });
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
                null,
                null,
                null);
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(withheld)));

        runner.run(ACCOUNT);

        var outcome = kept();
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
        when(attempts.keepWork(any(), any()))
                .thenThrow(new OnWorkFeedback.Refused(reason, "refused", new IllegalStateException()))
                .thenReturn(new CommitResult.WorkKept());

        assertThat(runner.run(ACCOUNT)).isOne();

        var outcomes = ArgumentCaptor.forClass(Outcome.Reviewed.class);
        verify(attempts, times(2)).keepWork(eq(lease), outcomes.capture());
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
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "mentor-model"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));
        when(pages.call(any(), eq(ACCOUNT), eq(PAGE), eq("write_practice_page"), eq("{}")))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("page", List.of(page(FeedbackState.READY))));

        assertThat(runner.run(ACCOUNT)).isOne();

        var order = inOrder(calls, workPlaces, pages, attempts);
        var asked = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        order.verify(calls).ask(asked.capture());
        order.verify(workPlaces).call(any(), any(), any(), any(), any());
        order.verify(attempts).keepWork(eq(lease), any());
        order.verify(pages).prompt(any(), eq(ACCOUNT));
        order.verify(calls).ask(asked.capture());
        order.verify(pages).call(any(), eq(ACCOUNT), eq(PAGE), any(), any());
        assertThat(asked.getAllValues().getFirst().prompt()).isEqualTo(PROMPT);
        assertThat(asked.getAllValues().getLast().prompt()).isEqualTo(PAGE);
        assertThat(asked.getAllValues().getLast().scope()).isEqualTo(new ReviewScope.Personal(ACCOUNT));
        assertThat(asked.getAllValues().getLast().route()).isEqualTo(ROUTE);
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
        assertThat(kept().work())
                .singleElement()
                .extracting(FeedbackDraft::model)
                .isEqualTo("mentor-model");
        var outcome = committed();
        assertThat(outcome.decision())
                .isEqualTo(new ReviewDecision(null, ReviewOutcome.SUBMITTED, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(outcome.work()).isEmpty();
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
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(pages.call(any(), anyLong(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("page", List.of(page(FeedbackState.WITHHELD))))
                .thenReturn(new WorkPlaceCompositions.Check.Refused(
                        WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID, List.of("no decision")));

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
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.NOTHING_TO_SAY);
    }

    /** A page with nothing new to say calls no model for it, and its withheld drafts commit beside the work's feedback. */
    @Test
    void shouldCommitAQuietPageWithoutAskingForIt() {
        var withheld = page(FeedbackState.WITHHELD);
        when(pages.prompt(any(), eq(ACCOUNT)))
                .thenReturn(Optional.of(new PracticePageCompositions.Session.Quiet(List.of(withheld))));
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));

        runner.run(ACCOUNT);

        verify(calls).ask(any());
        assertThat(committed().decision())
                .isEqualTo(new ReviewDecision(null, ReviewOutcome.NOTHING_TO_SAY, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(committed().page()).extracting(FeedbackDraft::id).containsExactly(withheld.id());
    }

    /** A second call is only for a cut or refused answer: when both first answers stand, the review makes no more calls. */
    @Test
    void shouldMakeTwoCallsWhenTheWorkAndThePageAnswerAtOnce() {
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));
        when(pages.call(any(), anyLong(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("page", List.of(page(FeedbackState.READY))));

        runner.run(ACCOUNT);

        var asked = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        verify(calls, times(2)).ask(asked.capture());
        assertThat(asked.getAllValues())
                .extracting(ReviewModelCalls.Call::prompt)
                .containsExactly(PROMPT, PAGE);
        assertThat(asked.getAllValues()).extracting(ReviewModelCalls.Call::lean).containsOnly(false);
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
        assertThat(committed().decision())
                .isEqualTo(new ReviewDecision(null, ReviewOutcome.SUBMITTED, ReviewOutcome.NO_CHECK_IN, null));
    }

    /**
     * The output limit cuts the page's answer: the page is asked once more, lean. When that is cut too, the page ends
     * with {@code OUTPUT_LIMIT}, and the work is never asked again and keeps its feedback.
     */
    @Test
    void shouldAskLeanOnceMoreForThePageAndKeepTheWorkWhenItIsCutAgain() {
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Cut());
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));

        runner.run(ACCOUNT);

        var asked = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        verify(calls, times(3)).ask(asked.capture());
        assertThat(asked.getAllValues()).extracting(ReviewModelCalls.Call::lean).containsExactly(false, false, true);
        assertThat(asked.getAllValues())
                .extracting(ReviewModelCalls.Call::prompt)
                .containsExactly(PROMPT, PAGE, PAGE);
        assertThat(committed().decision())
                .isEqualTo(new ReviewDecision(null, ReviewOutcome.OUTPUT_LIMIT, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(kept().work()).hasSize(1);
    }

    /** V21 (page): a page package that preparation refused is committed again as its reason; the work keeps its own. */
    @Test
    void shouldKeepTheWorkFeedbackWhenThePagePackageIsRefused() {
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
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
                .isEqualTo(new ReviewDecision(null, ReviewOutcome.OWNER_UNAVAILABLE, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(last.work()).isEmpty();
        assertThat(kept().work()).singleElement().extracting(FeedbackDraft::id).isEqualTo(work.id());
        assertThat(last.page()).isEmpty();
        assertThat(settled(ReviewOutcome.SUBMITTED)).isOne();
    }

    /**
     * The work is stored before anything of the page is read, so an error while the page is decided leaves it as it is.
     * The claim after it finds the work stored: it asks for the page alone, and counts no second work outcome.
     */
    @Test
    void shouldNotAskForTheWorkAgainAfterAnErrorOnThePage() {
        when(pages.prompt(any(), eq(ACCOUNT)))
                .thenThrow(new IllegalStateException("the page could not be read"))
                .thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));
        when(pages.call(any(), anyLong(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("page", List.of(page(FeedbackState.READY))));

        assertThatIllegalStateException().isThrownBy(() -> runner.run(ACCOUNT));
        verify(attempts).keepWork(eq(lease), any());
        verify(attempts, never()).commit(any(), any());
        when(intake.workKept(lease)).thenReturn(true);
        assertThat(runner.run(ACCOUNT)).isOne();

        var asked = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        verify(calls, times(2)).ask(asked.capture());
        assertThat(asked.getAllValues())
                .extracting(ReviewModelCalls.Call::prompt)
                .containsExactly(PROMPT, PAGE);
        verify(workPlaces).prompt(any());
        verify(attempts).keepWork(any(), any());
        assertThat(committed().decision())
                .isEqualTo(new ReviewDecision(null, ReviewOutcome.SUBMITTED, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(committed().page()).hasSize(1);
        assertThat(settled(ReviewOutcome.SUBMITTED)).isOne();
        assertThat(settled(ReviewOutcome.NOT_RUN)).isZero();
    }

    /** Work that could not be stored, as when the lease was lost or a rule ended the attempt, leaves nothing for a page. */
    @Test
    void shouldReadNoPageWhenTheWorkWasNotStored() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));
        when(attempts.keepWork(any(), any()))
                .thenReturn(new CommitResult.Lost())
                .thenReturn(
                        new CommitResult.Settled(MentorAttempt.EndReason.BASIS_CHANGED, MentorRequest.State.FAILED));

        assertThat(runner.run(ACCOUNT)).isZero();
        assertThat(settled(ReviewOutcome.NOT_RUN)).isZero();
        assertThat(runner.run(ACCOUNT)).isOne();

        verifyNoInteractions(pages);
        verify(attempts, never()).commit(any(), any());
        assertThat(settled(ReviewOutcome.NOT_RUN)).isOne();
        assertThat(settled(ReviewOutcome.SUBMITTED)).isZero();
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
        "INPUTS_GONE, AUTHORIZATION_CHANGED",
        "REVIEW_UNAVAILABLE, AUTHORIZATION_CHANGED",
        "ROUTE_CHANGED, NOT_ADMITTED",
        "ATTEMPT_ENDED, STALE_ATTEMPT"
    })
    void shouldEndTheAttemptWhenThePageCallIsRefusedForTheWholeAttempt(String reason, Refusal refusal) {
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Refused(reason, true));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));

        runner.run(ACCOUNT);

        assertThat(kept().work()).hasSize(1);
        verify(attempts).commit(lease, new Outcome.Failed(refusal));
        verify(pages, never()).call(any(), anyLong(), any(), any(), any());
    }

    /**
     * ADR 0160 item 6: no private signal decides whether the feedback on the work is released. A page call refused for
     * the budget, its time or an answer that nothing can be read from still commits the work's checked feedback on the
     * last claim. The page's outcome and the counter both say why its feedback is missing. The page's call ends before the
     * lease does, so the commit has time.
     */
    @ParameterizedTest
    @CsvSource({
        "BUDGET, true, LIMIT_REACHED",
        "WORK_SPENT, true, LIMIT_REACHED",
        "WORK_TIME, true, TIMED_OUT",
        "STATUS_413, true, TOO_LONG",
        "RESPONSE_TOO_LARGE, false, ANSWER_INVALID",
        "RESPONSE_UNREADABLE, false, ANSWER_INVALID",
        "NO_ANSWER, false, TIMED_OUT",
        "STATUS_400, true, PROVIDER_REFUSED"
    })
    void shouldCommitTheWorkWhenOnlyThePageCallIsRefused(String reason, boolean ended, ReviewOutcome page) {
        claimed(true);
        var work = refusedPage(reason, ended);

        assertThat(runner.run(ACCOUNT)).isOne();

        var asked = asked(2);
        assertThat(asked)
                .extracting(ReviewModelCalls.Call::deadline)
                .containsOnly(lease.leasedUntil().minus(MentorReviewRunner.COMMIT_MARGIN));
        var outcome = committed();
        assertThat(outcome.decision()).isEqualTo(new ReviewDecision(null, page, ReviewOutcome.NO_CHECK_IN, null));
        assertThat(kept().work()).singleElement().extracting(FeedbackDraft::id).isEqualTo(work.id());
        assertThat(outcome.page()).isEmpty();
        assertThat(meters.get(MentorMetrics.REVIEW_CALL_REFUSED)
                        .tag("refusal", "page_" + page.name().toLowerCase(Locale.ROOT))
                        .counter()
                        .count())
                .isOne();
        assertThat(meters.get(MentorMetrics.PROVIDER_UNAVAILABLE)
                        .tag("owner", "person")
                        .counter()
                        .count())
                .as("a call that the provider did not answer is a sign of its outage on the last claim too")
                .isEqualTo(reason.equals("NO_ANSWER") ? 1 : 0);
    }

    /**
     * Before the last claim, a page call that a later claim can make commits nothing beside the stored work: the lease
     * lapses, and the next claim asks for the page alone. The page has only the time that the work left of the lease, so
     * its spent time counts as passing too.
     */
    @ParameterizedTest
    @CsvSource({
        "CAPACITY, false, 1",
        "BUDGET_HELD, false, 1",
        "STATUS_429, false, 1",
        "STATUS_502, false, 1",
        "NO_ANSWER, false, 0",
        "RESPONSE_UNREADABLE, false, 0",
        "WORK_TIME, true, 0"
    })
    void shouldLeaveThePageToALaterClaimWhenItsCallCanStillBeMade(String reason, boolean ended, int returned) {
        refusedPage(reason, ended);

        assertThat(runner.run(ACCOUNT)).isZero();

        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
        verify(attempts, never()).commit(any(), any());
        verify(attempts, times(returned)).returnClaim(lease);
    }

    /**
     * A session that paid for an answer before the refused call spends its claim. Else each claim of a long outage would
     * pay for that answer again.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldSpendTheClaimOfASessionThatGotAnAnswer(boolean cut) {
        when(calls.ask(any()))
                .thenReturn(cut ? new ReviewModelCalls.Answer.Cut() : new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Refused("STATUS_429", false));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID));

        assertThat(runner.run(ACCOUNT)).isZero();

        asked(2);
        verify(attempts, never()).keepWork(any(), any());
        verify(attempts, never()).returnClaim(any());
    }

    /** The same holds for the page. On the last claim, the answer that the page got is its outcome. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepThePagesRefusedAnswerOnTheLastClaimOnly(boolean last) {
        claimed(last);
        when(workPlaces.prompt(any())).thenReturn(Optional.empty());
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.NoCall())
                .thenReturn(new ReviewModelCalls.Answer.Refused("STATUS_429", false));

        runner.run(ACCOUNT);

        verify(attempts, never()).returnClaim(any());
        if (last) assertThat(committed().decision().advice()).isEqualTo(ReviewOutcome.ANSWER_INVALID);
        else verify(attempts, never()).commit(any(), any());
    }

    /** The page waits out an outage as the work does: no number of claims without an answer decides it. */
    @ParameterizedTest
    @ValueSource(strings = {"CAPACITY", "BUDGET_HELD", "STATUS_429", "STATUS_504"})
    void shouldNeverDecideThePageForACallThatCostNothing(String reason) {
        claimed(true);
        refusedPage(reason, false);

        assertThat(runner.run(ACCOUNT)).isZero();

        verify(attempts, never()).commit(any(), any());
        verify(attempts).returnClaim(lease);
    }

    /** A page call that would meet the same refusal again decides the page on the first claim. */
    @ParameterizedTest
    @CsvSource({"BUDGET, LIMIT_REACHED", "STATUS_413, TOO_LONG", "STATUS_400, PROVIDER_REFUSED"})
    void shouldDecideThePageAtOnceWhenALaterClaimCannotMakeItsCall(String reason, ReviewOutcome page) {
        refusedPage(reason, true);

        assertThat(runner.run(ACCOUNT)).isOne();

        assertThat(committed().decision().advice()).isEqualTo(page);
    }

    /** The work's answer passes its check, and the page's call is refused. */
    private FeedbackDraft refusedPage(String reason, boolean ended) {
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Refused(reason, ended));
        var work = draft(null);
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(work)));
        return work;
    }

    /**
     * A provider that refuses the work's call for good, such as a prompt that is too long, says nothing about the
     * person's practice page: the refusal is the work's outcome, and the page is still asked for.
     */
    @ParameterizedTest
    @CsvSource({"STATUS_413, TOO_LONG", "STATUS_400, PROVIDER_REFUSED"})
    void shouldStillWriteThePageWhenTheProviderRefusesTheWorksCall(String reason, ReviewOutcome outcome) {
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Refused(reason, true))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(pages.call(any(), anyLong(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("page", List.of(page(FeedbackState.READY))));

        assertThat(runner.run(ACCOUNT)).isOne();

        assertThat(kept().decision().work()).isEqualTo(outcome);
        assertThat(kept().work()).isEmpty();
        assertThat(committed().decision().advice()).isEqualTo(ReviewOutcome.SUBMITTED);
    }

    /**
     * With no work call there is no feedback to keep: a passing refusal of the page's call commits nothing, so a later
     * claim asks again, and a final one ends the attempt with its reason.
     */
    @Test
    void shouldTreatARefusedPageCallAsTheAttemptsOwnWhenTheWorkMadeNoCall() {
        when(workPlaces.prompt(any())).thenReturn(Optional.empty());
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Refused("CAPACITY", false))
                .thenReturn(new ReviewModelCalls.Answer.Refused("BUDGET", true));

        assertThat(runner.run(ACCOUNT)).isZero();
        verify(attempts, never()).commit(any(), any());

        runner.run(ACCOUNT);
        verify(attempts).commit(lease, new Outcome.Failed(Refusal.LIMITS_CHANGED));
    }

    /**
     * A call that cost nothing gives its claim back, for a person and for a work place. A call that the provider can
     * bill, because it reached the provider or got an answer that cannot be read, spends the claim, and so does a final
     * refusal. A call that the provider failed is counted at once, while its request still waits.
     */
    @ParameterizedTest
    @CsvSource({
        "STATUS_503, false, 1, 1",
        "STATUS_429, false, 1, 1",
        "STATUS_400, true, 0, 0",
        "CAPACITY, false, 1, 0",
        "BUDGET_HELD, false, 1, 0",
        "NO_ANSWER, false, 0, 1",
        "RESPONSE_UNREADABLE, false, 0, 0",
        "RESPONSE_TOO_LARGE, false, 0, 0",
        "BUDGET, true, 0, 0"
    })
    void shouldReturnTheClaimOnlyOfACallThatCostNothing(String reason, boolean ended, int returned, int failed) {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Refused(reason, ended));
        var place = new ReviewScope.WorkPlace(WORKSPACE, 5L);
        var placeLease = new WorkPlaceAttemptLease(
                place, UUID.randomUUID(), UUID.randomUUID(), 1, 2L, UUID.randomUUID(), lease.leasedUntil(), false);
        when(places.claim(place, MentorReviewRunner.LEASE)).thenReturn(Optional.of(placeLease));
        when(places.prepare(placeLease)).thenReturn(new PrepareResult.Prepared(ROUTE, List.of()));
        when(places.sealed(placeLease))
                .thenReturn(Optional.of(new SealedReviewRef(WORKSPACE, REVIEW, JOB, "admission")));
        when(places.commit(any(), any()))
                .thenReturn(
                        new CommitResult.Settled(MentorAttempt.EndReason.LIMIT_REACHED, MentorRequest.State.FAILED));

        runner.run(ACCOUNT);
        runner.run(place);

        verify(attempts, times(returned)).returnClaim(lease);
        verify(places, times(returned)).returnClaim(placeLease);
        for (String owner : List.of("person", "work_place"))
            assertThat(meters.get(MentorMetrics.PROVIDER_UNAVAILABLE)
                            .tag("owner", owner)
                            .counter()
                            .count())
                    .as(owner)
                    .isEqualTo(failed);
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
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        when(attempts.keepWork(any(), any()))
                .thenReturn(new CommitResult.WorkKept())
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

    /**
     * V21 (work): the composer says nothing, its check refuses, the model calls no tool, or the output limit cuts its
     * answer.
     */
    @Test
    void shouldCommitEachSilenceWithItsReason() {
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.NoCall())
                .thenReturn(new ReviewModelCalls.Answer.NoCall())
                .thenReturn(new ReviewModelCalls.Answer.NoCall())
                .thenReturn(new ReviewModelCalls.Answer.Cut());
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of()))
                .thenReturn(new WorkPlaceCompositions.Check.Refused(
                        WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED, List.of("no support")));

        runner.run(ACCOUNT);
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.NOTHING_TO_SAY);
        assertThat(kept().decision().workRefusal()).isNull();
        runner.run(ACCOUNT);
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.CHECK_REFUSED);
        assertThat(kept().decision().workRefusal())
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED);
        assertThat(checkRefused(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED))
                .isOne();
        runner.run(ACCOUNT);
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.ANSWER_INVALID);
        assertThat(kept().decision().workRefusal()).isNull();
        runner.run(ACCOUNT);
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.OUTPUT_LIMIT);
    }

    /**
     * The check refuses the first answer for its text: the model is asked once more on the same prompt, with what it sent
     * and why it was refused, and the corrected answer is submitted. No refusal is recorded.
     */
    @Test
    void shouldAskOnceMoreWithTheReasonsWhenTheCheckRefusesTheText() {
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{\"summary\":\"first\"}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Called("{\"summary\":\"second\"}", "m"));
        when(workPlaces.call(any(), any(), eq(PROMPT), any(), eq("{\"summary\":\"first\"}")))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID));
        when(workPlaces.call(any(), any(), eq(PROMPT), any(), eq("{\"summary\":\"second\"}")))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));

        runner.run(ACCOUNT);

        var asked = asked(2);
        assertThat(asked.getFirst().prompt()).isEqualTo(PROMPT);
        var correction = asked.getLast().prompt();
        assertThat(correction.session()).isEqualTo(PROMPT.session());
        assertThat(correction.system()).isEqualTo(PROMPT.system());
        assertThat(correction.input())
                .startsWith(PROMPT.input())
                .contains("{\"summary\":\"first\"}", "- the reason", "check_package");
        assertThat(asked.getLast())
                .usingRecursiveComparison()
                .ignoringFields("prompt")
                .isEqualTo(asked.getFirst());
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
        assertThat(kept().decision().workRefusal()).isNull();
        assertThat(checkRefused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))
                .isZero();
    }

    /**
     * An answer is corrected twice at most: when the check refuses the third one too, the outcome is its refusal. Each
     * correction carries only the last answer, and only the last correction says that it is the last.
     */
    @Test
    void shouldCorrectAnAnswerTwiceAtMost() {
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{\"summary\":\"first\"}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Called("{\"summary\":\"second\"}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Called("{\"summary\":\"third\"}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.NOT_JSON))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.TEXT_REFUSED));

        runner.run(ACCOUNT);

        var asked = asked(3);
        assertThat(asked.get(1).prompt().input())
                .contains("{\"summary\":\"first\"}")
                .doesNotContain("last call");
        assertThat(asked.get(2).prompt().input())
                .contains("{\"summary\":\"second\"}", "last call")
                .doesNotContain("{\"summary\":\"first\"}");
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.CHECK_REFUSED);
        assertThat(kept().decision().workRefusal()).isEqualTo(WorkPlaceCompositions.CheckRefusal.TEXT_REFUSED);
        assertThat(checkRefused(WorkPlaceCompositions.CheckRefusal.TEXT_REFUSED))
                .isOne();
    }

    /** The words of a refusal can hold a number of the person's feedback: only the model reads them. */
    @Test
    void shouldGiveTheWordsOfARefusalOnlyToTheModel() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Refused(
                        WorkPlaceCompositions.CheckRefusal.TEXT_REFUSED, List.of("The summary: 7919791979197.")));
        var logger = (Logger) LoggerFactory.getLogger("de.tum.cit.aet.hephaestus.mentor");
        var lines = new ListAppender<ILoggingEvent>();
        lines.start();
        logger.addAppender(lines);
        try {
            runner.run(ACCOUNT);
        } finally {
            logger.detachAppender(lines);
        }

        assertThat(asked(3).getLast().prompt().input()).contains("7919791979197");
        assertThat(kept().decision().toString()).contains("TEXT_REFUSED").doesNotContain("7919791979197");
        assertThat(lines.list)
                .isNotEmpty()
                .extracting(line -> line.getFormattedMessage() + line.getKeyValuePairs())
                .noneMatch(line -> line.contains("7919791979197"));
        assertThat(meters.getMeters())
                .noneMatch(meter -> meter.getId().toString().contains("7919791979197"));
    }

    /** The answer to the second correction is submitted like a first one. */
    @Test
    void shouldSubmitTheAnswerToTheSecondCorrection() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));

        runner.run(ACCOUNT);

        asked(3);
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
    }

    /**
     * The check accepts an answer with advice, for example that it repeats itself: the model is asked once more. The
     * accepted answer stands when the next one fails its check, or when no further call is possible.
     */
    @Test
    void shouldAskOnceMoreForAdviceAndKeepTheAcceptedAnswerWhenTheNextIsNoBetter() {
        var accepted = draft(null);
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(advised(accepted))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID));

        runner.run(ACCOUNT);

        assertThat(asked(2).getLast().prompt().input()).contains("passed the check", "- the advice", "last call");
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
        assertThat(kept().work()).singleElement().extracting(FeedbackDraft::id).isEqualTo(accepted.id());
    }

    @Test
    void shouldKeepTheAcceptedAnswerWhenTheCallForAdviceIsRefused() {
        var accepted = draft(null);
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Refused("BUDGET", true));
        when(workPlaces.call(any(), any(), any(), any(), any())).thenReturn(advised(accepted));

        runner.run(ACCOUNT);

        assertThat(kept().work()).singleElement().extracting(FeedbackDraft::id).isEqualTo(accepted.id());
    }

    /**
     * Another review commented on the work during the call for advice. The accepted answer has not read that comment, so
     * its send would be withheld: the session starts once more instead.
     */
    @Test
    void shouldStartAgainWhenThePublicHistoryChangedDuringTheCallForAdvice() {
        var fresh = draft(null);
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(advised(draft(null)))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(fresh)));

        runner.run(ACCOUNT);

        verify(workPlaces, times(2)).prompt(any());
        assertThat(asked(3).getLast().prompt()).isEqualTo(PROMPT);
        assertThat(kept().work()).singleElement().extracting(FeedbackDraft::id).isEqualTo(fresh.id());
    }

    /** The better answer replaces the accepted one, and advice on it asks for nothing more. */
    @Test
    void shouldSubmitTheAnswerToTheAdvice() {
        var better = draft(null);
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(advised(draft(null)))
                .thenReturn(advised(better));

        runner.run(ACCOUNT);

        asked(2);
        assertThat(kept().work()).singleElement().extracting(FeedbackDraft::id).isEqualTo(better.id());
    }

    /**
     * Another review communicated on the work while the model wrote: the session starts once more on a fresh prompt, and
     * the answer to that one is submitted. A second change ends with the refusal.
     */
    @Test
    void shouldStartTheWorksSessionOnceMoreWhenThePublicHistoryChanged() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));

        runner.run(ACCOUNT);

        verify(workPlaces, times(2)).prompt(any());
        assertThat(asked(2)).extracting(ReviewModelCalls.Call::prompt).containsExactly(PROMPT, PROMPT);
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
    }

    /** A refusal that no other answer can change makes no further call: the review pays for nothing that cannot help. */
    @ParameterizedTest
    @EnumSource(
            value = WorkPlaceCompositions.CheckRefusal.class,
            mode = EnumSource.Mode.EXCLUDE,
            names = {"NOT_JSON", "DRAFT_INVALID", "TEXT_REFUSED", "PUBLIC_HISTORY_CHANGED"})
    void shouldNotAskAgainWhenNoOtherAnswerCouldPass(WorkPlaceCompositions.CheckRefusal reason) {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any())).thenReturn(refused(reason));

        runner.run(ACCOUNT);

        asked(1);
        assertThat(kept().decision().workRefusal()).isEqualTo(reason);
    }

    /** An answer without the tool call is asked for once more too. */
    @Test
    void shouldAskOnceMoreWhenTheModelCallsNoTool() {
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.NoCall())
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));

        runner.run(ACCOUNT);

        assertThat(asked(2).getLast().prompt().input())
                .startsWith(PROMPT.input())
                .contains("without calling");
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
    }

    /** A correction that the gateway refuses takes the path of a first call's refusal, as a lean call's does. */
    @ParameterizedTest
    @CsvSource({"BUDGET, true, LIMITS_CHANGED", "STATUS_502, false, "})
    void shouldEndOrKeepTheAttemptAsTheCorrectionsRefusalSays(String reason, boolean ended, @Nullable Refusal refusal) {
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Refused(reason, ended));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID));

        runner.run(ACCOUNT);

        asked(2);
        if (refusal == null) verify(attempts, never()).commit(any(), any());
        else verify(attempts).commit(lease, new Outcome.Failed(refusal));
        verify(attempts, never()).keepWork(any(), any());
    }

    /**
     * A correction that no later claim can make, or whose calls used the time of this claim, leaves the refused answer:
     * the request records why the work has no comment, and the practice page still gets its call.
     */
    @ParameterizedTest
    @CsvSource({"STATUS_502, false, true", "WORK_TIME, true, false"})
    void shouldKeepTheRefusedAnswerAndAskForThePageWhenItsCorrectionCannotBeMade(
            String reason, boolean ended, boolean last) {
        claimed(last);
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Refused(reason, ended))
                .thenReturn(new ReviewModelCalls.Answer.NoCall());
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID));

        runner.run(ACCOUNT);

        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.CHECK_REFUSED);
        assertThat(kept().decision().workRefusal()).isEqualTo(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID);
        assertThat(committed().decision().advice()).isEqualTo(ReviewOutcome.ANSWER_INVALID);
    }

    /** The same holds for the session that a changed public history started again. */
    @Test
    void shouldKeepTheChangedHistoryWhenTheLastClaimCannotAskAgain() {
        claimed(true);
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Refused("STATUS_502", false));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED));

        runner.run(ACCOUNT);

        asked(2);
        assertThat(kept().decision().workRefusal())
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED);
    }

    /**
     * The most calls of one claim: each session is cut, then corrected twice, and the work's session starts once more. The
     * gateway counts them, so one more than its limit would end the attempt. A correction after a cut stays lean.
     */
    @Test
    void shouldStayWithinTheCallsOfAClaimInTheLongestCase() {
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(calls.ask(any()))
                .thenAnswer(asked -> asked.<ReviewModelCalls.Call>getArgument(0).lean()
                        ? new ReviewModelCalls.Answer.Called("{}", "m")
                        : new ReviewModelCalls.Answer.Cut());
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft(null))));
        when(pages.call(any(), anyLong(), any(), any(), any()))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("page", List.of(page(FeedbackState.READY))));

        runner.run(ACCOUNT);

        var asked = asked(MentorCallFixtures.CALLS_PER_EPOCH);
        assertThat(asked)
                .extracting(ReviewModelCalls.Call::lean)
                .containsExactly(false, true, true, true, false, true, true, true, false, true, true, true);
        assertThat(asked.subList(0, 8))
                .extracting(call -> call.prompt().session())
                .containsOnly(ReviewModelCalls.Session.WORK_PLACE);
        assertThat(asked.subList(8, 12))
                .extracting(call -> call.prompt().session())
                .containsOnly(ReviewModelCalls.Session.PRACTICE_PAGE);
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
        assertThat(committed().decision().advice()).isEqualTo(ReviewOutcome.SUBMITTED);
    }

    private List<ReviewModelCalls.Call> asked(int times) {
        var asked = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        verify(calls, times(times)).ask(asked.capture());
        return asked.getAllValues();
    }

    private static WorkPlaceCompositions.Check refused(WorkPlaceCompositions.CheckRefusal reason) {
        return new WorkPlaceCompositions.Check.Refused(reason, List.of("the reason"));
    }

    private static WorkPlaceCompositions.Check advised(FeedbackDraft draft) {
        return new WorkPlaceCompositions.Check.Checked("draft", List.of(draft), List.of("the advice"));
    }

    /** An answer that the output limit cut is asked once more, lean, and the lean answer is checked as the first. */
    @Test
    void shouldAskLeanOnceMoreAfterTheOutputLimitCutTheAnswer() {
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Cut())
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "mentor-model"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft("sealed-job-model"))));

        runner.run(ACCOUNT);

        var call = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        verify(calls, times(2)).ask(call.capture());
        assertThat(call.getAllValues()).extracting(ReviewModelCalls.Call::lean).containsExactly(false, true);
        assertThat(call.getAllValues())
                .extracting(ReviewModelCalls.Call::leaseEpoch)
                .containsOnly(2L);
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
    }

    /** When the lean call is cut too, the review ends with {@code OUTPUT_LIMIT} and makes no third call. */
    @Test
    void shouldEndWithTheOutputLimitWhenTheLeanCallIsCutToo() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Cut());

        runner.run(ACCOUNT);

        verify(calls, times(2)).ask(any());
        assertThat(kept().decision().work()).isEqualTo(ReviewOutcome.OUTPUT_LIMIT);
        verify(workPlaces, never()).call(any(), any(), any(), any(), any());
    }

    /**
     * A lean call that the gateway refuses takes the path of a first call's refusal: a final refusal ends the attempt,
     * and a passing one commits nothing, so a later claim starts again with a full call.
     */
    @ParameterizedTest
    @CsvSource({"WORK_SPENT, true, LIMITS_CHANGED", "STATUS_502, false, "})
    void shouldEndOrKeepTheAttemptAsTheLeanCallsRefusalSays(String reason, boolean ended, @Nullable Refusal refusal) {
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Cut())
                .thenReturn(new ReviewModelCalls.Answer.Refused(reason, ended));

        runner.run(ACCOUNT);

        verify(calls, times(2)).ask(any());
        if (refusal == null) verify(attempts, never()).commit(any(), any());
        else verify(attempts).commit(lease, new Outcome.Failed(refusal));
    }

    /** A work place's review takes the same lean call after a cut answer. */
    @Test
    void shouldAskLeanOnceMoreForAWorkPlaceAfterTheOutputLimitCutTheAnswer() {
        var place = new ReviewScope.WorkPlace(WORKSPACE, 5L);
        var placeLease = new WorkPlaceAttemptLease(
                place, UUID.randomUUID(), UUID.randomUUID(), 1, 4L, UUID.randomUUID(), lease.leasedUntil(), false);
        when(places.claim(place, MentorReviewRunner.LEASE)).thenReturn(Optional.of(placeLease));
        when(places.prepare(placeLease)).thenReturn(new PrepareResult.Prepared(ROUTE, List.of()));
        when(places.sealed(placeLease))
                .thenReturn(Optional.of(new SealedReviewRef(WORKSPACE, REVIEW, JOB, "admission")));
        when(places.commit(any(), any()))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Cut())
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "mentor-model"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft("sealed-job-model"))));

        runner.run(place);

        var call = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        verify(calls, times(2)).ask(call.capture());
        assertThat(call.getAllValues()).extracting(ReviewModelCalls.Call::lean).containsExactly(false, true);
        assertThat(call.getAllValues()).extracting(ReviewModelCalls.Call::scope).containsOnly(place);
        var outcome = ArgumentCaptor.forClass(Outcome.class);
        verify(places).commit(eq(placeLease), outcome.capture());
        assertThat(((Outcome.Reviewed) outcome.getValue()).decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
    }

    /**
     * A refused answer whose commit records nothing, as when a newer claim holds the attempt, is not counted, and its line
     * says that the commit did not record it.
     */
    @Test
    void shouldNotCountARefusalWhenTheCommitDoesNotRecordIt() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Refused(
                        WorkPlaceCompositions.CheckRefusal.NOT_JSON, List.of("not json")));
        when(attempts.keepWork(any(), any())).thenReturn(new CommitResult.Lost());
        var logger = (Logger) LoggerFactory.getLogger(ReviewCallRefusals.class);
        var lines = new ListAppender<ILoggingEvent>();
        lines.start();
        logger.addAppender(lines);
        try {
            runner.run(ACCOUNT);
        } finally {
            logger.detachAppender(lines);
        }

        assertThat(kept().decision().workRefusal()).isEqualTo(WorkPlaceCompositions.CheckRefusal.NOT_JSON);
        assertThat(checkRefused(WorkPlaceCompositions.CheckRefusal.NOT_JSON)).isZero();
        assertThat(lines.list)
                .extracting(ILoggingEvent::getFormattedMessage)
                .contains("The work place refused the mentor's answer; the commit did not record it");
    }

    /** Each step that can refuse an answer has its own series, which reads 0 before the first refusal. */
    @Test
    void shouldCountEachCheckRefusalFromZero() {
        for (var refusal : WorkPlaceCompositions.CheckRefusal.values())
            assertThat(checkRefused(refusal)).as("%s", refusal).isZero();
    }

    private double checkRefused(WorkPlaceCompositions.CheckRefusal refusal) {
        return meters.get(MentorMetrics.CHECK_REFUSED)
                .tag("refusal", refusal.name())
                .counter()
                .count();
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
     * A review with no public Not met result has no handoff, so the seal wrote none, and no model is called. Each such
     * silence records its own reason, never that the handoff expired: an obvious pass has nothing to say. A Not met
     * result that names no linked author, or that a feedback setting keeps off the work, is withheld feedback, even in
     * a partial review. A partial review with nothing
     * public is no pass, as a capture or evidence failure is never a claim about the work. An item with no work place,
     * such as an issue, has no decision about the work at all.
     */
    @ParameterizedTest
    @CsvSource({
        "NOTHING_TO_SAY, COMPLETE, NOTHING_TO_SAY",
        "NOTHING_TO_SAY, PARTIAL, REVIEW_PARTIAL",
        "NO_LINKED_AUTHOR, COMPLETE, NO_LINKED_AUTHOR",
        "NO_LINKED_AUTHOR, PARTIAL, NO_LINKED_AUTHOR",
        "NOT_ENABLED, COMPLETE, NOT_ENABLED",
        "NOT_ENABLED, PARTIAL, NOT_ENABLED",
        "NO_WORK_PLACE, COMPLETE, NOT_RUN",
        "NO_WORK_PLACE, PARTIAL, NOT_RUN"
    })
    void shouldRecordWhyAReviewHasNoHandoffWithoutCallingTheModel(
            WorkPlaceCompositions.Silence silence, ReviewStatus status, ReviewOutcome work) {
        when(workPlaces.prompt(any())).thenReturn(Optional.empty());
        when(workPlaces.silence(any())).thenReturn(Optional.of(silence));
        when(onWork.status(WORKSPACE, REVIEW)).thenReturn(Optional.of(status));

        runner.run(ACCOUNT);

        verifyNoInteractions(calls);
        assertThat(committed().decision().work()).isEqualTo(work);
    }

    /**
     * A work place's review takes the same decision as a person's, bound to the work place alone: the call names the
     * work place, the commit records the work outcome and no advice or contact, and no account's step runs.
     */
    @Test
    void shouldDecideAWorkPlacesReviewWithNoPersonalStep() {
        var place = new ReviewScope.WorkPlace(WORKSPACE, 5L);
        var placeLease = new WorkPlaceAttemptLease(
                place, UUID.randomUUID(), UUID.randomUUID(), 1, 4L, UUID.randomUUID(), lease.leasedUntil(), false);
        when(places.claim(place, MentorReviewRunner.LEASE)).thenReturn(Optional.of(placeLease));
        when(places.prepare(placeLease)).thenReturn(new PrepareResult.Prepared(ROUTE, List.of()));
        when(places.sealed(placeLease))
                .thenReturn(Optional.of(new SealedReviewRef(WORKSPACE, REVIEW, JOB, "admission")));
        when(places.commit(any(), any()))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "mentor-model"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(draft("sealed-job-model"))));

        assertThat(runner.run(place)).isOne();

        var call = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        verify(calls).ask(call.capture());
        assertThat(call.getValue().scope()).isEqualTo(place);
        assertThat(call.getValue().leaseEpoch()).isEqualTo(4L);
        var outcome = ArgumentCaptor.forClass(Outcome.class);
        verify(places).commit(eq(placeLease), outcome.capture());
        assertThat(((Outcome.Reviewed) outcome.getValue()).decision())
                .isEqualTo(new ReviewDecision(ReviewOutcome.SUBMITTED, null, null, null));
        verifyNoInteractions(attempts, intake, pages);
    }

    /** A work place agrees no check-in, so its refused answer names the step beside the work outcome alone. */
    @Test
    void shouldNameTheStepThatRefusedAWorkPlacesAnswer() {
        var place = new ReviewScope.WorkPlace(WORKSPACE, 5L);
        var placeLease = new WorkPlaceAttemptLease(
                place, UUID.randomUUID(), UUID.randomUUID(), 1, 4L, UUID.randomUUID(), lease.leasedUntil(), false);
        when(places.claim(place, MentorReviewRunner.LEASE)).thenReturn(Optional.of(placeLease));
        when(places.prepare(placeLease)).thenReturn(new PrepareResult.Prepared(ROUTE, List.of()));
        when(places.sealed(placeLease))
                .thenReturn(Optional.of(new SealedReviewRef(WORKSPACE, REVIEW, JOB, "admission")));
        when(places.commit(any(), any()))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "mentor-model"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Refused(
                        WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID, List.of("no support")));

        runner.run(place);

        var outcome = ArgumentCaptor.forClass(Outcome.class);
        verify(places).commit(eq(placeLease), outcome.capture());
        assertThat(((Outcome.Reviewed) outcome.getValue()).decision())
                .isEqualTo(new ReviewDecision(
                        ReviewOutcome.CHECK_REFUSED,
                        null,
                        null,
                        null,
                        WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID));
        assertThat(checkRefused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))
                .isOne();
    }

    /**
     * A work place has no person and no consent: when the proxy refuses its call for the AI choice, the workspace no
     * longer allows the model, so the request ends not admitted, never as a changed consent.
     */
    @Test
    void shouldEndAWorkPlacesRequestNotAdmittedWhenTheProxyRefusesItsModel() {
        var place = new ReviewScope.WorkPlace(WORKSPACE, 5L);
        var placeLease = new WorkPlaceAttemptLease(
                place, UUID.randomUUID(), UUID.randomUUID(), 1, 4L, UUID.randomUUID(), lease.leasedUntil(), false);
        when(places.claim(place, MentorReviewRunner.LEASE)).thenReturn(Optional.of(placeLease));
        when(places.prepare(placeLease)).thenReturn(new PrepareResult.Prepared(ROUTE, List.of()));
        when(places.sealed(placeLease))
                .thenReturn(Optional.of(new SealedReviewRef(WORKSPACE, REVIEW, JOB, "admission")));
        when(places.commit(any(), any()))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Refused("AI_CHOICE", true));

        runner.run(place);

        var outcome = ArgumentCaptor.forClass(Outcome.class);
        verify(places).commit(eq(placeLease), outcome.capture());
        assertThat(outcome.getValue()).isEqualTo(new Outcome.Failed(Refusal.NOT_ADMITTED));
        verifyNoInteractions(attempts);
    }

    /**
     * A review with no handoff, such as one in a workspace whose work copy is off, still writes the person's practice
     * page: the work stays silent, and only the page's call is made.
     */
    @Test
    void shouldWriteThePracticePageWhenTheWorkHasNoHandoff() {
        when(workPlaces.prompt(any())).thenReturn(Optional.empty());
        when(pages.prompt(any(), eq(ACCOUNT))).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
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
                "sealed-job-model",
                COPIED,
                null);
        when(workPlaces.prompt(any())).thenReturn(Optional.of(new WorkPlaceCompositions.Session.Quiet(List.of(quiet))));

        assertThat(runner.run(ACCOUNT)).isOne();

        verifyNoInteractions(calls);
        verify(workPlaces, never()).call(any(), any(), any(), any(), any());
        var outcome = kept();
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
        "INPUTS_GONE, true, AUTHORIZATION_CHANGED, authorization_changed",
        "ROUTE_CHANGED, true, NOT_ADMITTED, not_admitted",
        "BUDGET, true, LIMITS_CHANGED, limits_changed",
        "REVIEW_UNAVAILABLE, true, AUTHORIZATION_CHANGED, review_unavailable",
        "WORK_SPENT, true, LIMITS_CHANGED, limits_changed",
        "STATUS_401, true, PROVIDER_REFUSED, provider_refused",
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

    /** A refusal that is private to the people of the review is counted, and no line names the review with it. */
    @ParameterizedTest
    @CsvSource({
        "AUTHORITY_CHANGED, authorization_changed, 1",
        "INPUTS_GONE, authorization_changed, 0",
        "AI_CHOICE, consent_changed, 0"
    })
    void shouldOnlyCountARefusalThatIsPrivateToAPerson(String reason, String tag, int lines) {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Refused(reason, true));
        var logger = (Logger) LoggerFactory.getLogger(ReviewCallRefusals.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            runner.run(ACCOUNT);

            assertThat(logged(appender)).hasSize(lines);
            assertThat(meters.get(MentorMetrics.REVIEW_CALL_REFUSED)
                            .tag("refusal", tag)
                            .counter()
                            .count())
                    .isOne();
        } finally {
            logger.detachAppender(appender);
        }
    }

    /** The commit asks for authority again, so it can store a private end for a call refused for another reason. */
    @ParameterizedTest
    @ValueSource(strings = {"ROUTE_CHANGED", "BUDGET"})
    void shouldLogAPrivateEndOfARefusedCallAsAChangedAuthorization(String reason) {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Refused(reason, true));
        var end = new CommitResult.Settled(MentorAttempt.EndReason.CONSENT_CHANGED, MentorRequest.State.FAILED);
        when(attempts.commit(any(), any())).thenReturn(end);
        when(attempts.keepWork(any(), any())).thenReturn(end);

        assertThat(loggedEndReasons("mentor.review.call_refused")).containsExactly("AUTHORIZATION_CHANGED");
    }

    /** The same for an answer that the check refused. */
    @Test
    void shouldLogAPrivateEndOfARefusedAnswerAsAChangedAuthorization() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(refused(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID));
        var end = new CommitResult.Settled(MentorAttempt.EndReason.CONSENT_CHANGED, MentorRequest.State.FAILED);
        when(attempts.commit(any(), any())).thenReturn(end);
        when(attempts.keepWork(any(), any())).thenReturn(end);

        assertThat(loggedEndReasons("mentor.review.check_refused")).containsExactly("AUTHORIZATION_CHANGED");
    }

    /** Runs the review and gives the end reason of each log record of that event. */
    private List<Object> loggedEndReasons(String event) {
        var logger = (Logger) LoggerFactory.getLogger(ReviewCallRefusals.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            runner.run(ACCOUNT);
        } finally {
            logger.detachAppender(appender);
        }
        return logged(appender).stream()
                .map(line -> line.getKeyValuePairs().stream()
                        .collect(Collectors.toMap(pair -> pair.key, pair -> pair.value)))
                .filter(fields -> event.equals(fields.get("event.name")))
                .map(fields -> fields.get("mentor.attempt.end_reason"))
                .toList();
    }

    /** Each value of the refusal counter reads 0 from start, so its alert has a series before the first refusal. */
    @Test
    void shouldRegisterEveryRefusalAtZeroWhenItStarts() {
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
                        "provider_refused",
                        "review_unavailable",
                        "page_limit_reached",
                        "page_timed_out",
                        "page_too_long",
                        "page_answer_invalid",
                        "page_provider_refused");
    }

    /**
     * A stalled model call holds only its own slot. The tick returns at once and starts at most {@link
     * MentorReviewRunner#SLOTS} attempts at once, the account whose request ends first leading.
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
            // The claims end by themselves. Stopping the runner here can interrupt one, and Awaitility then fails the
            // wait of a later test with that thread's exception.
            stalled.countDown();
        }
    }

    /** Two reviews of one person are of different work: the second starts while the first still waits for its model. */
    @Test
    void shouldStartASecondReviewOfAPersonWhileTheFirstRuns() throws Exception {
        var stalled = new CountDownLatch(1);
        var started = new CountDownLatch(2);
        when(attempts.claim(anyLong(), eq(MentorRequest.Kind.REVIEW), eq(WorkClass.BACKGROUND), eq(1), any()))
                .thenAnswer(call -> {
                    started.countDown();
                    stalled.await(10, TimeUnit.SECONDS);
                    return List.of();
                });
        when(intake.due(MentorReviewRunner.SLOTS * 4)).thenReturn(List.of(ACCOUNT));
        try {
            runner.tick();
            runner.tick();

            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            stalled.countDown();
        }
    }

    /**
     * A team's slot answers a member's question before it runs the team's review, on the review runner's own schedule.
     */
    @Test
    void shouldAnswerATeamsQuestionBeforeItsReviewInTheTeamsSlot() {
        var team = new ReviewScope.Team(1L, UUID.randomUUID());
        when(teamAttempts.teams(any(), anyInt())).thenReturn(List.of(team));
        var question = teamLease(team);
        var review = teamLease(team);
        when(teamAttempts.claim(team, WorkClass.INTERACTIVE, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(question));
        when(teamAttempts.claim(team, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(review));

        runner.tick();

        verify(teamWork, timeout(5_000)).run(review);
        var order = inOrder(questionWork, teamWork);
        order.verify(questionWork).run(question);
        order.verify(teamWork).run(review);
    }

    /**
     * A tick whose owner listing fails counts it as the step run and starts no listed owner. The team pass still runs in
     * the free slots, so a failing listing cannot leave the teams' work to expire.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCountAFailedListingAndStillRunTheTeams(boolean accountsFail) {
        if (accountsFail)
            when(intake.due(MentorReviewRunner.SLOTS * 4)).thenThrow(new IllegalStateException("listing"));
        else when(places.due(MentorReviewRunner.SLOTS * 4)).thenThrow(new IllegalStateException("listing"));
        var team = new ReviewScope.Team(1L, UUID.randomUUID());
        when(teamAttempts.teams(any(), anyInt())).thenReturn(List.of(team));
        var claimed = teamLease(team);
        when(teamAttempts.claim(team, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(claimed));

        runner.tick();

        verify(teamWork, timeout(5_000)).run(claimed);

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
                places,
                intake,
                transactions,
                workPlaces,
                new ReviewSessions(calls, pages),
                onWork,
                new MentorReviewProperties(false),
                new SimpleMeterRegistry(),
                teamAttempts,
                teamWork,
                questionWork);

        off.tick();

        verifyNoInteractions(intake, places);
    }

    /** Each listed team gets at most one claimed attempt, on its own thread; one team's failure does not stop the next. */
    @Test
    void shouldRunOneClaimedReviewPerTeamAndGoOnWhenOneTeamsWorkFails() {
        var first = new ReviewScope.Team(1L, UUID.randomUUID());
        var second = new ReviewScope.Team(1L, UUID.randomUUID());
        when(teamAttempts.teams(any(), anyInt())).thenReturn(List.of(first, second));
        var failing = teamLease(first);
        var running = teamLease(second);
        when(teamAttempts.claim(first, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(failing));
        when(teamAttempts.claim(second, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(running));
        when(teamWork.run(failing)).thenThrow(new IllegalStateException("work"));

        runner.tick();

        verify(teamWork, timeout(5_000)).run(failing);
        verify(teamWork, timeout(5_000)).run(running);
    }

    /** A failed account attempt logs its failure's class and stack; a model reply quoted in its message stays out. */
    @Test
    void shouldLogAFailedAccountAttemptWithoutItsMessage() {
        when(intake.due(MentorReviewRunner.SLOTS * 4)).thenReturn(List.of(ACCOUNT));
        var failure = new IllegalStateException("reply: private work text", new RuntimeException("cause text"));
        when(attempts.claim(ACCOUNT, MentorRequest.Kind.REVIEW, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenThrow(failure);
        var logger = (Logger) LoggerFactory.getLogger(MentorReviewRunner.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            runner.tick();

            var logged = await().atMost(Duration.ofSeconds(5))
                    .until(
                            () -> logged(appender).stream()
                                    .filter(event -> event.getMessage().contains("failed for one owner"))
                                    .findFirst(),
                            Optional::isPresent)
                    .orElseThrow();
            assertThat(logged.getLevel()).isEqualTo(Level.WARN);
            var thrown = Objects.requireNonNull(logged.getThrowableProxy());
            assertThat(thrown.getMessage()).isEqualTo(IllegalStateException.class.getName());
            assertThat(thrown.getCause()).isNull();
            assertThat(thrown.getStackTraceElementProxyArray()).hasSameSizeAs(failure.getStackTrace());
        } finally {
            logger.detachAppender(appender);
        }
    }

    /** A failed team attempt logs its failure's class and stack; a model reply quoted in its message stays out. */
    @Test
    void shouldLogAFailedTeamAttemptWithoutItsMessage() {
        var team = new ReviewScope.Team(1L, UUID.randomUUID());
        when(teamAttempts.teams(any(), anyInt())).thenReturn(List.of(team));
        var lease = teamLease(team);
        when(teamAttempts.claim(team, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(lease));
        var failure = new IllegalStateException("reply: private work text", new RuntimeException("cause text"));
        when(teamWork.run(lease)).thenThrow(failure);
        var logger = (Logger) LoggerFactory.getLogger(MentorReviewRunner.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            runner.tick();

            var logged = await().atMost(Duration.ofSeconds(5))
                    .until(
                            () -> logged(appender).stream()
                                    .filter(event -> event.getMessage().contains("failed for one team"))
                                    .findFirst(),
                            Optional::isPresent)
                    .orElseThrow();
            assertThat(logged.getLevel()).isEqualTo(Level.WARN);
            var thrown = Objects.requireNonNull(logged.getThrowableProxy());
            assertThat(thrown.getMessage()).isEqualTo(IllegalStateException.class.getName());
            assertThat(thrown.getCause()).isNull();
            assertThat(thrown.getStackTraceElementProxyArray()).hasSameSizeAs(failure.getStackTrace());
        } finally {
            logger.detachAppender(appender);
        }
    }

    /** A copy of what the appender holds. Logback appends under the appender's lock, so the copy takes it too. */
    private static List<ILoggingEvent> logged(ListAppender<ILoggingEvent> appender) {
        synchronized (appender) {
            return List.copyOf(appender.list);
        }
    }

    private static TeamAttemptLease teamLease(ReviewScope.Team team) {
        return new TeamAttemptLease(
                team,
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                WorkClass.BACKGROUND,
                1,
                UUID.randomUUID(),
                Instant.now());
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

    /** The work's part, stored before the attempt ends. */
    private Outcome.Reviewed kept() {
        var work = ArgumentCaptor.forClass(Outcome.Reviewed.class);
        verify(attempts, atLeastOnce()).keepWork(eq(lease), work.capture());
        assertThat(work.getValue().page()).isEmpty();
        return work.getValue();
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
                model,
                COPIED,
                null);
    }
}
