package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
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
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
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

    private final MentorAttempts attempts = mock(MentorAttempts.class);
    private final MentorWorkPlaceAttempts places = mock(MentorWorkPlaceAttempts.class);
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
    private final MentorTeamAttempts teamAttempts = mock(MentorTeamAttempts.class);
    private final TeamReviewWork teamWork = mock(TeamReviewWork.class);
    private final TeamQuestionWork questionWork = mock(TeamQuestionWork.class);
    private final MentorReviewRunner runner = new MentorReviewRunner(
            attempts,
            places,
            intake,
            transactions,
            workPlaces,
            calls,
            onWork,
            new MentorReviewProperties(true),
            meters,
            teamAttempts,
            teamWork,
            questionWork);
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
        when(intake.sealed(lease)).thenReturn(Optional.of(new SealedReviewRef(WORKSPACE, REVIEW, JOB, "admission")));
        when(workPlaces.prompt(any())).thenReturn(Optional.of(new WorkPlaceCompositions.Session.Open(PROMPT)));
        when(attempts.commit(any(), any()))
                .thenReturn(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
    }

    @Test
    void shouldKeepTheCheckedEditWhenRecordingTheMentorsModel() {
        var edit = new FeedbackDraft.Edit(UUID.randomUUID(), "draft");
        var correction = draft("sealed-job-model").withEdit(edit);
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("{}", "mentor-model"));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of(correction)));

        assertThat(runner.run(ACCOUNT)).isOne();

        assertThat(committed().work()).singleElement().satisfies(draft -> {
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
        assertThat(call.getValue().deadline()).isEqualTo(lease.leasedUntil());
        var outcome = committed();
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

    /**
     * V21 (work): the composer says nothing, its check refuses, the model calls no tool, or the output limit cuts its
     * answer.
     */
    @Test
    void shouldCommitEachSilenceWithItsReason() {
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.Called("{}", "m"))
                .thenReturn(new ReviewModelCalls.Answer.NoCall())
                .thenReturn(new ReviewModelCalls.Answer.Cut());
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of()))
                .thenReturn(new WorkPlaceCompositions.Check.Refused(
                        WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED, List.of("no support")));

        runner.run(ACCOUNT);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.NOTHING_TO_SAY);
        assertThat(committed().decision().workRefusal()).isNull();
        runner.run(ACCOUNT);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.CHECK_REFUSED);
        assertThat(committed().decision().workRefusal())
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED);
        assertThat(checkRefused(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED))
                .isOne();
        runner.run(ACCOUNT);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.ANSWER_INVALID);
        assertThat(committed().decision().workRefusal()).isNull();
        runner.run(ACCOUNT);
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.OUTPUT_LIMIT);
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
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.SUBMITTED);
    }

    /** When the lean call is cut too, the review ends with {@code OUTPUT_LIMIT} and makes no third call. */
    @Test
    void shouldEndWithTheOutputLimitWhenTheLeanCallIsCutToo() {
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Cut());

        runner.run(ACCOUNT);

        verify(calls, times(2)).ask(any());
        assertThat(committed().decision().work()).isEqualTo(ReviewOutcome.OUTPUT_LIMIT);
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
                place, UUID.randomUUID(), UUID.randomUUID(), 1, 4L, UUID.randomUUID(), lease.leasedUntil());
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
        when(attempts.commit(any(), any())).thenReturn(new CommitResult.Lost());
        var logger = (Logger) LoggerFactory.getLogger(MentorReviewRunner.class);
        var lines = new ListAppender<ILoggingEvent>();
        lines.start();
        logger.addAppender(lines);
        try {
            runner.run(ACCOUNT);
        } finally {
            logger.detachAppender(lines);
        }

        assertThat(committed().decision().workRefusal()).isEqualTo(WorkPlaceCompositions.CheckRefusal.NOT_JSON);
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

    /** V21 (work): an expired handoff, or a refused copy authority, gives no session, and no model is called. */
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
     * public is no pass, as a capture or evidence failure is never a claim about the work.
     */
    @ParameterizedTest
    @CsvSource({
        "NOTHING_TO_SAY, COMPLETE, NOTHING_TO_SAY",
        "NOTHING_TO_SAY, PARTIAL, REVIEW_PARTIAL",
        "NO_LINKED_AUTHOR, COMPLETE, NO_LINKED_AUTHOR",
        "NO_LINKED_AUTHOR, PARTIAL, NO_LINKED_AUTHOR",
        "NOT_ENABLED, COMPLETE, NOT_ENABLED",
        "NOT_ENABLED, PARTIAL, NOT_ENABLED"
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
                place, UUID.randomUUID(), UUID.randomUUID(), 1, 4L, UUID.randomUUID(), lease.leasedUntil());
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
        verifyNoInteractions(attempts, intake);
    }

    /** A work place agrees no check-in, so its refused answer names the step beside the work outcome alone. */
    @Test
    void shouldNameTheStepThatRefusedAWorkPlacesAnswer() {
        var place = new ReviewScope.WorkPlace(WORKSPACE, 5L);
        var placeLease = new WorkPlaceAttemptLease(
                place, UUID.randomUUID(), UUID.randomUUID(), 1, 4L, UUID.randomUUID(), lease.leasedUntil());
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
                place, UUID.randomUUID(), UUID.randomUUID(), 1, 4L, UUID.randomUUID(), lease.leasedUntil());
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
        "STATUS_400, true, PROVIDER_REFUSED, provider_refused",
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
                        "review_unavailable");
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
                calls,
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
