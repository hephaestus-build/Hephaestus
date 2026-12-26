package de.tum.cit.aet.hephaestus.mentor.composer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.mentor.context.PublicFeedbackSnapshot;
import de.tum.cit.aet.hephaestus.mentor.context.providers.PublicHistoryContentSource;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.AdmittedResultProjectionService;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackCompositionInputs;
import de.tum.cit.aet.hephaestus.mentor.job.WorkPlaceHandoffRepository;
import de.tum.cit.aet.hephaestus.mentor.job.WorkPlaceHandoffRow;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Which handoff the mentor's work place reads (follow-up 16), and which of its points it offers (C11): a point that the
 * developer answered before the session's cutoff is left out, as the legacy plan leaves it out.
 */
@Tag("unit")
class WorkPlaceCompositionsAdapterTest {
    private static final JsonMapper MAPPER = new JsonMapper();
    private static final long WORKSPACE = 3L;
    private static final long DEVELOPER = 5L;
    private static final UUID REVIEW = UUID.fromString("8a3f0f4c-7d0e-4c55-9d43-1b2d9f2f4a10");
    private static final UUID JOB = UUID.fromString("0f8b5d0e-4b9e-4a43-8f60-6c1f2b0e9a21");
    private static final SealedReviewRef SEALED = new SealedReviewRef(WORKSPACE, REVIEW, JOB, "admission");
    private static final Instant CUTOFF = Instant.parse("2026-12-09T10:00:00Z");

    /** The pull-request scenario's two public Not met results, each with one problem. */
    private static final UUID HANDLES_ERRORS = UUID.fromString("30000000-0000-4000-8000-000000000001");

    private static final UUID DROPPED_FAILURE = UUID.fromString("40000000-0000-4000-8000-000000000001");
    private static final UUID DESCRIBES_CHANGES = UUID.fromString("30000000-0000-4000-8000-000000000002");
    private static final UUID NO_REASON = UUID.fromString("40000000-0000-4000-8000-000000000002");

    private final WorkPlaceHandoffRepository handoffs = mock(WorkPlaceHandoffRepository.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final PublicHistoryContentSource history = mock(PublicHistoryContentSource.class);
    private final AdmittedResultQuery admitted = mock(AdmittedResultQuery.class);
    private final AdmittedResultProjectionService projection = mock(AdmittedResultProjectionService.class);
    private final FeedbackHistoryQuery publication = mock(FeedbackHistoryQuery.class);
    private final FeedbackRepair repairs = mock(FeedbackRepair.class);
    private final TransactionTemplate transactions = new TransactionTemplate() {
        @Override
        public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    };
    private final WorkPlaceCompositionsAdapter adapter = new WorkPlaceCompositionsAdapter(
            handoffs,
            jobs,
            assignments,
            history,
            receipts,
            admitted,
            projection,
            new WorkPlaceDrafts(publication, repairs),
            transactions,
            MAPPER,
            Clock.systemUTC());

    /**
     * A live handoff of the same review that another job wrote is not the sealed job's: the mentor reads no history for
     * it and gets no session, though the sealed job itself still holds the event's admission.
     */
    @Test
    void shouldReadNoWorkPlaceFromAnotherJobsHandoff() {
        var handoff = mock(WorkPlaceHandoffRow.class);
        when(handoff.getJobId()).thenReturn(UUID.randomUUID());
        when(handoffs.findByWorkspaceIdAndReviewIdAndProducerAndExpiresAtAfter(
                        eq(WORKSPACE), eq(REVIEW), eq(WorkPlaceHandoffRow.Producer.COMPOSER), any()))
                .thenReturn(Optional.of(handoff));
        when(jobs.findByIdAndWorkspaceId(eq(JOB), anyLong())).thenReturn(Optional.of(job()));

        assertThat(adapter.prompt(SEALED)).isEmpty();
        verifyNoInteractions(receipts, history);
    }

    /**
     * A Disagree answered before the cutoff leaves its point out: its result, whose only problem it is, is not offered,
     * and the other result is. The cutoff is the database time that the session read once.
     */
    @Test
    void shouldLeaveAPointAnsweredBeforeTheCutoffOutOfTheSession() throws IOException {
        var rows = sealedPullRequest(Set.of(DROPPED_FAILURE));

        var prompt = open(adapter.prompt(SEALED));

        assertThat(prompt.answerCutoff()).isEqualTo(CUTOFF);
        assertThat(prompt.toolParameters())
                .doesNotContain(HANDLES_ERRORS.toString())
                .contains(DESCRIBES_CHANGES.toString());
        verify(jobs, times(1)).databaseClock();
        verify(projection).answeredProblems(any(), eq(rows), eq(CUTOFF));
    }

    /** No answer before the cutoff leaves no point out: an answer after it changes nothing in this session. */
    @Test
    void shouldKeepAPointThatNoAnswerBeforeTheCutoffLeftOut() throws IOException {
        sealedPullRequest(Set.of());

        var prompt = open(adapter.prompt(SEALED));

        assertThat(prompt.toolParameters()).contains(HANDLES_ERRORS.toString()).contains(DESCRIBES_CHANGES.toString());
    }

    /**
     * The check reads the answers at the prompt's cutoff, not at a new one, and refuses a draft that cites an answered
     * point, as it refuses any citation outside the session: nothing is built, so nothing reaches the work.
     */
    @Test
    void shouldRefuseACheckThatCitesAnAnsweredPoint() throws IOException {
        var rows = sealedPullRequest(Set.of(DROPPED_FAILURE));
        var prompt = open(adapter.prompt(SEALED));

        var check = adapter.call(
                PlaceKind.WORK_PLACE, SEALED, prompt, prompt.toolName(), MAPPER.writeValueAsString(raisingBoth()));

        assertThat(check).isInstanceOf(WorkPlaceCompositions.Check.Refused.class);
        verify(jobs, times(1)).databaseClock();
        verify(projection, times(2)).answeredProblems(any(), eq(rows), eq(CUTOFF));
        verify(projection, never()).anchors(eq(rows), any(byte[].class));
    }

    @Test
    void shouldPointToTheNotesOnlyWhenTheyAreTheWholeAnswerToACommand() {
        var job = job();
        var ref = new Evidence.Ref(HANDLES_ERRORS.toString(), DROPPED_FAILURE.toString());
        var note = new ReviewOnWork.InlineNote(
                "Report the failure.", List.of(ref), new ReviewOnWork.Anchor(DROPPED_FAILURE.toString(), 0));
        var notes = new ReviewOnWork.ComposedReview(null, List.of(note), List.of());
        assertThat(adapter.answer(job, notes)).isSameAs(notes);

        when(assignments.requestedByComment(job)).thenReturn(true);
        var answer = adapter.answer(job, notes);
        assertThat(answer.summary())
                .isEqualTo(new ReviewOnWork.Summary("See the review notes on the changed files.", List.of(ref)));
        assertThat(answer.inline()).containsExactly(note);
        assertThat(adapter.answer(job, answer)).isSameAs(answer);
        var quiet = new ReviewOnWork.ComposedReview(null, List.of(), List.of());
        assertThat(adapter.answer(job, quiet)).isSameAs(quiet);
    }

    /**
     * A newer review measured one of two practices again. The gate withholds a whole package that cites the replaced
     * result, so the session does not offer it and the other result keeps its comment.
     */
    @Test
    void shouldNotOfferAResultThatEndedAfterTheSeal() throws IOException {
        sealedPullRequest(Set.of());
        ended(Set.of(HANDLES_ERRORS));

        assertThat(open(adapter.prompt(SEALED)).toolParameters())
                .doesNotContain(HANDLES_ERRORS.toString())
                .contains(DESCRIBES_CHANGES.toString());
    }

    /** A result that ends while the model writes refuses the draft that cites it, and the model may correct the draft. */
    @Test
    void shouldAskAgainForADraftThatCitesAResultThatEndedMeanwhile() throws IOException {
        sealedPullRequest(Set.of());
        var prompt = open(adapter.prompt(SEALED));
        ended(Set.of(HANDLES_ERRORS));

        assertThat(adapter.call(
                        PlaceKind.WORK_PLACE,
                        SEALED,
                        prompt,
                        prompt.toolName(),
                        raisingBoth().toString()))
                .isInstanceOfSatisfying(
                        WorkPlaceCompositions.Check.Refused.class,
                        refused -> assertThat(refused.correctable()).isTrue());
    }

    @Test
    void shouldSayNothingWhenEveryResultWithAProblemEndedAfterTheSeal() throws IOException {
        sealedPullRequest(Set.of());
        ended(Set.of(HANDLES_ERRORS, DESCRIBES_CHANGES));

        assertThat(adapter.prompt(SEALED)).contains(new WorkPlaceCompositions.Session.Quiet(List.of()));
    }

    private void ended(Set<UUID> results) {
        when(admitted.ended(eq(WORKSPACE), any())).thenReturn(results);
    }

    /** The same draft passes the session's own check when no point was answered: only the answer refuses it. */
    @Test
    void shouldAcceptTheSameDraftWhenNoPointWasAnswered() throws IOException {
        var handoff = handoff();
        var publicHistory = MAPPER.valueToTree(snapshot());

        assertThat(WorkPlaceComposer.check(WorkPlaceComposer.session(handoff, publicHistory, Set.of()), raisingBoth())
                        .draft())
                .isNotNull();
        assertThat(WorkPlaceComposer.check(
                                WorkPlaceComposer.session(handoff, publicHistory, Set.of(DROPPED_FAILURE)),
                                raisingBoth())
                        .draft())
                .isNull();
    }

    /**
     * Every point answered: the review is quiet, as a quiet answer leaves it. The session is the withheld draft that a
     * quiet answer gives, resting on both public results, with no copy for the work and no answer's reason.
     */
    @Test
    void shouldMakeTheReviewQuietWhenEveryPointWasAnswered() throws IOException {
        sealedPullRequest(Set.of(DROPPED_FAILURE, NO_REASON));

        var session = adapter.prompt(SEALED).orElseThrow();

        assertThat(session).isInstanceOf(WorkPlaceCompositions.Session.Quiet.class);
        var drafts = ((WorkPlaceCompositions.Session.Quiet) session).drafts();
        assertThat(drafts).singleElement().satisfies(draft -> {
            assertThat(draft.destination()).isEqualTo(FeedbackDestination.ON_WORK);
            assertThat(draft.state()).isEqualTo(FeedbackState.WITHHELD);
            assertThat(draft.stopReason()).isEqualTo(FeedbackStopReason.COMPOSER_WITHHELD);
            assertThat(draft.copies()).isEmpty();
            assertThat(draft.basis())
                    .extracting(FeedbackBasisInput::resultId)
                    .containsExactly(HANDLES_ERRORS, DESCRIBES_CHANGES);
        });
        assertThat(drafts)
                .extracting(FeedbackDraft::stopReason)
                .doesNotContain(FeedbackStopReason.REACTED_DISAGREE, FeedbackStopReason.REACTED_NOT_APPLICABLE);
    }

    @Test
    void shouldRefuseAQuietDraftWhenTheCaptureIsLostAfterReadingHistory() throws IOException {
        var rows = sealedPullRequest(Set.of(DROPPED_FAILURE, NO_REASON));
        var capture = sealed().root();
        when(receipts.vouchesForOriginalCopy(capture.copyId(), JOB, WORKSPACE, capture.attempt()))
                .thenReturn(true, false);

        assertThat(adapter.prompt(SEALED)).isEmpty();

        verify(projection).answeredProblems(any(), eq(rows), eq(CUTOFF));
        verify(projection, never()).anchors(eq(rows), any(byte[].class));
    }

    @Test
    void shouldStageOnlyTheCheckedCorrectionOfAListedCopy() throws IOException {
        var rows = sealedPullRequest(Set.of());
        var target = snapshot().history().feedback().getFirst().id();
        var prompt = open(adapter.prompt(SEALED));
        assertThat(prompt.system()).contains("edit_own", "editOf");
        assertThat(prompt.input()).contains(target.toString()).doesNotContain("shadow composition");
        assertThat(MAPPER.readTree(prompt.toolParameters())
                        .path("properties")
                        .path("editOf")
                        .path("enum"))
                .isEqualTo(MAPPER.valueToTree(List.of(target.toString())));
        allowDraft(rows);
        var arguments = correction(target.toString());

        var check = adapter.call(PlaceKind.WORK_PLACE, SEALED, prompt, prompt.toolName(), arguments);

        assertThat(check).isInstanceOfSatisfying(WorkPlaceCompositions.Check.Checked.class, checked -> {
            var draft = checked.drafts().getFirst();
            assertThat(draft.edit()).isEqualTo(new FeedbackDraft.Edit(target, checked.draftId()));
            assertThat(draft.copies()).hasSize(2);
            verify(repairs).check(draft, target, checked.draftId());
        });
        assertThat(adapter.call(
                        PlaceKind.WORK_PLACE,
                        SEALED,
                        prompt,
                        prompt.toolName(),
                        MAPPER.readTree(arguments).toPrettyString()))
                .isEqualTo(check);
        verify(repairs, never()).prepare(any(), any(), any());
        when(repairs.check(any(), any(), any())).thenThrow(new IllegalArgumentException("Human edit"));
        assertThat(adapter.call(PlaceKind.WORK_PLACE, SEALED, prompt, prompt.toolName(), arguments))
                .isInstanceOfSatisfying(
                        WorkPlaceCompositions.Check.Refused.class,
                        refused -> assertThat(refused.correctable()).isFalse());
    }

    /**
     * An answer that repeats itself or the last summary passes the check: the advice names what repeats, and the drafts
     * are the ones that stand without it.
     */
    @Test
    void shouldAcceptAnAnswerThatRepeatsAndSayWhatRepeats() throws IOException {
        var rows = sealedPullRequest(Set.of());
        var prompt = open(adapter.prompt(SEALED));
        allowDraft(rows);
        var draft = (ObjectNode) raisingBoth();
        String summary = draft.path("summary").path("body").asString();

        assertThat(adviceOn(prompt, draft)).noneMatch(line -> line.contains("last one on this work"));

        when(publication.repeatsLastSummary(WORKSPACE, 1L, DEVELOPER, summary)).thenReturn(true);
        assertThat(adviceOn(prompt, draft)).anyMatch(line -> line.contains("last one on this work"));
    }

    private List<String> adviceOn(WorkPlaceCompositions.Prompt prompt, JsonNode draft) {
        var check = adapter.call(PlaceKind.WORK_PLACE, SEALED, prompt, prompt.toolName(), draft.toString());
        assertThat(check).isInstanceOf(WorkPlaceCompositions.Check.Checked.class);
        var checked = (WorkPlaceCompositions.Check.Checked) check;
        assertThat(checked.drafts()).isNotEmpty();
        return checked.advice();
    }

    @Test
    void shouldRefuseAnEditBeforeCheckingTheTargetWhenPublicHistoryChanged() throws IOException {
        var rows = sealedPullRequest(Set.of());
        var prompt = open(adapter.prompt(SEALED));
        var target = snapshot().history().feedback().getFirst().id().toString();
        allowDraft(rows);
        when(publication.publicationRefusal(WORKSPACE, 1L, REVIEW, DEVELOPER, prompt.publicationContext()))
                .thenReturn(Optional.of(FeedbackStopReason.PUBLIC_HISTORY_CHANGED));

        var check = adapter.call(PlaceKind.WORK_PLACE, SEALED, prompt, prompt.toolName(), correction(target));

        assertThat(check)
                .isInstanceOfSatisfying(
                        WorkPlaceCompositions.Check.Refused.class,
                        refused -> assertThat(refused.reason())
                                .isEqualTo(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED));
        verifyNoInteractions(repairs);
    }

    @Test
    void shouldCheckSupportAnchorsAndTextBeforeOfferingAnEditForRepair() throws IOException {
        var rows = sealedPullRequest(Set.of());
        var prompt = open(adapter.prompt(SEALED));
        var target = snapshot().history().feedback().getFirst().id().toString();
        var draft = MAPPER.readTree(correction(target));
        var unsupported = draft.deepCopy();
        ((ObjectNode) unsupported.path("summary"))
                .putArray("basedOn")
                .add(UUID.randomUUID().toString());
        var moved = draft.deepCopy();
        ((ObjectNode) moved.path("inline").path(0).path("anchor")).put("citationIndex", 99);
        var hostile = draft.deepCopy();
        ((ObjectNode) hostile.path("summary")).put("body", "Ask @octocat why fetches retry.");
        for (var rejected : List.of(unsupported, moved, hostile)) {
            assertThat(adapter.call(PlaceKind.WORK_PLACE, SEALED, prompt, prompt.toolName(), rejected.toString()))
                    .isInstanceOfSatisfying(
                            WorkPlaceCompositions.Check.Refused.class,
                            refused -> assertThat(refused.reason())
                                    .isEqualTo(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID));
        }
        verifyNoInteractions(repairs);
        verify(projection, never()).anchors(eq(rows), any(byte[].class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"70000000-0000-4000-8000-000000000002", "70000000-0000-4000-8000-000000000099", "c1", ""})
    void shouldNeverTurnAnUnavailableUnlistedOrNativeTargetIntoANewPost(String target) throws IOException {
        sealedPullRequest(Set.of());
        var prompt = open(adapter.prompt(SEALED));
        var check = adapter.call(PlaceKind.WORK_PLACE, SEALED, prompt, prompt.toolName(), correction(target));

        assertThat(check)
                .isInstanceOfSatisfying(
                        WorkPlaceCompositions.Check.Refused.class,
                        refused -> assertThat(refused.reason())
                                .isEqualTo(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID));
        verifyNoInteractions(repairs);
    }

    private static String correction(String target) throws IOException {
        var draft = (ObjectNode) raisingBoth();
        return draft.put("editOf", target).toString();
    }

    // ---------------------------------------------------------------- fixtures

    private void allowDraft(List<AdmittedResultSnapshot> rows) {
        when(projection.anchors(eq(rows), any(byte[].class)))
                .thenReturn(Map.of(
                        new ComposedFeedback.Anchor(DROPPED_FAILURE, 0),
                        new FeedbackAnchor("src/App.java", 15, 15, CitationSide.NEW)));
    }

    private static WorkPlaceCompositions.Prompt open(Optional<WorkPlaceCompositions.Session> session) {
        assertThat(session).containsInstanceOf(WorkPlaceCompositions.Session.Open.class);
        return ((WorkPlaceCompositions.Session.Open) session.orElseThrow()).prompt();
    }

    /** An issue and a pull request review take no comment, so their silence on the work says nothing about a pass. */
    @ParameterizedTest
    @ValueSource(strings = {"scm.issue", "scm.pull_request_review"})
    void shouldTellAnItemWithNoWorkPlaceFromNothingToSay(String kind) {
        when(jobs.findByIdAndWorkspaceId(eq(JOB), anyLong())).thenReturn(Optional.of(job()));
        reviewed(kind);

        assertThat(adapter.silence(SEALED)).contains(WorkPlaceCompositions.Silence.NO_WORK_PLACE);
        verify(admitted, never()).forAttempt(anyLong(), any(), any(), anyInt());
    }

    private void reviewed(String kind) {
        var review = mock(ReviewSnapshot.class);
        when(review.item()).thenReturn(new ItemRef(WORKSPACE, 2, new ItemKind(kind), 20L, null, null));
        when(assignments.review(any())).thenReturn(review);
    }

    private static ReviewJob job() {
        var job = new ReviewJob();
        job.setId(JOB);
        job.setReviewId(REVIEW);
        RuntimeJobTestData.initialize(job, WORKSPACE);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admission");
        return job;
    }

    /**
     * The sealed job of the pull-request scenario with its live handoff and public history, the database time
     * {@link #CUTOFF}, and {@code answered} as the problems answered before it.
     *
     * @return the sealed attempt's admitted results
     */
    private List<AdmittedResultSnapshot> sealedPullRequest(Set<UUID> answered) throws IOException {
        var input = sealed();
        var scoped = WorkPlaceScope.of(input).orElseThrow();
        var row = mock(WorkPlaceHandoffRow.class);
        when(row.getJobId()).thenReturn(JOB);
        when(row.getWorkspaceId()).thenReturn(WORKSPACE);
        when(row.getPayload()).thenReturn(scoped.payload());
        when(row.getPayloadDigest()).thenReturn(scoped.digest());
        when(handoffs.findByWorkspaceIdAndReviewIdAndProducerAndExpiresAtAfter(
                        eq(WORKSPACE), eq(REVIEW), eq(WorkPlaceHandoffRow.Producer.COMPOSER), any()))
                .thenReturn(Optional.of(row));
        when(jobs.findByIdAndWorkspaceId(eq(JOB), anyLong())).thenReturn(Optional.of(job()));
        when(jobs.databaseClock()).thenReturn(CUTOFF);
        var capture = input.root();
        when(receipts.vouchesForOriginalCopy(capture.copyId(), JOB, WORKSPACE, capture.attempt()))
                .thenReturn(true);
        when(receipts.indexLateRead(any(), any(), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(history.publicSameItemFeedback(any(), any()))
                .thenReturn(new PublicHistoryContentSource.PublicHistoryRead(snapshot(), List.of(), List.of()));
        var candidate = mock(ResultCandidate.class);
        when(candidate.developerId()).thenReturn(DEVELOPER);
        when(candidate.summary()).thenReturn("The new catch hides the failure");
        when(candidate.explanation()).thenReturn("The catch returns null and records nothing.");
        when(candidate.evidence()).thenReturn(new ResultEvidence(List.of(), null, null, List.of()));
        var problem = mock(ProblemCandidate.class);
        when(problem.summary()).thenReturn("The failure is dropped");
        when(problem.explanation()).thenReturn("The caller sees no reason.");
        var failure = new AdmittedProblemSnapshot(DROPPED_FAILURE, problem);
        var rows = List.of(
                new AdmittedResultSnapshot(HANDLES_ERRORS, candidate, List.of(failure)),
                new AdmittedResultSnapshot(DESCRIBES_CHANGES, candidate, List.of()));
        when(admitted.forAttempt(anyLong(), any(), any(), anyInt())).thenReturn(rows);
        when(projection.answeredProblems(any(), eq(rows), eq(CUTOFF))).thenReturn(answered);
        return rows;
    }

    private static WorkPlaceHandoff handoff() throws IOException {
        var scoped = WorkPlaceScope.of(sealed()).orElseThrow();
        return WorkPlaceScope.read(scoped.payload(), scoped.digest());
    }

    private static WorkPlaceScope.Sealed sealed() throws IOException {
        var basis = ComposerReplay.basis(ComposerReplay.load("pull-request-published"));
        byte[] request = FeedbackCompositionInputs.request(
                        ReviewKind.ITEM,
                        ReviewOrigin.REQUEST,
                        Set.of(FeedbackDestination.ON_WORK),
                        basis.capabilities(),
                        MAPPER)
                .orElseThrow();
        var forms = new ArrayList<String>();
        MAPPER.readTree(request).path("onWorkCopyForms").forEach(form -> forms.add(form.asString()));
        return WorkPlaceShadowComparisonTest.sealed(basis.inputs(), basis.admission(), forms);
    }

    private static PublicFeedbackSnapshot snapshot() throws IOException {
        var basis = ComposerReplay.basis(ComposerReplay.load("pull-request-published"));
        return MAPPER.treeToValue(Objects.requireNonNull(basis.history()), PublicFeedbackSnapshot.class);
    }

    /** The scenario's first {@code check_package}: a note on the dropped failure and a summary on the reason. */
    private static JsonNode raisingBoth() throws IOException {
        return ComposerReplay.load("pull-request-published")
                .path("responses")
                .get(0)
                .path("arguments");
    }

    /**
     * With no public Not met result, the work place has nothing to say, unless a Not met result stays private only
     * because it names no linked author, or only because a feedback setting keeps it off the work. Then the silence is
     * withheld feedback, never a pass.
     */
    @Test
    void shouldTellAMissingLinkedAuthorAndAWithholdingSettingFromNothingToSay() {
        when(jobs.findByIdAndWorkspaceId(eq(JOB), anyLong())).thenReturn(Optional.of(job()));
        reviewed("scm.pull_request");
        var notMet = result(ResultOutcome.NOT_MET);
        var met = result(ResultOutcome.MET);
        when(admitted.forAttempt(anyLong(), any(), any(), anyInt())).thenReturn(List.of(notMet, met));
        when(projection.results(any(), any())).thenReturn(List.of());

        when(projection.unlinkedAuthorResultIds(any(), any())).thenReturn(Set.of(met.id()));
        assertThat(adapter.silence(SEALED)).contains(WorkPlaceCompositions.Silence.NOTHING_TO_SAY);

        when(projection.unlinkedAuthorResultIds(any(), any())).thenReturn(Set.of(notMet.id()));
        assertThat(adapter.silence(SEALED)).contains(WorkPlaceCompositions.Silence.NO_LINKED_AUTHOR);

        when(projection.unlinkedAuthorResultIds(any(), any())).thenReturn(Set.of());
        when(projection.placeWithheldResultIds(any(), any())).thenReturn(Set.of(met.id()));
        assertThat(adapter.silence(SEALED)).contains(WorkPlaceCompositions.Silence.NOTHING_TO_SAY);

        when(projection.placeWithheldResultIds(any(), any())).thenReturn(Set.of(notMet.id()));
        assertThat(adapter.silence(SEALED)).contains(WorkPlaceCompositions.Silence.NOT_ENABLED);
    }

    /**
     * A later attempt that sealed what an earlier one staged captured nothing itself: the work place reads and vouches
     * under the capture's receipt, wherever the handoff lists it. Here a staged copy of another attempt comes first.
     */
    @Test
    void shouldIndexTheReadOnTheCapturesReceiptWhereverTheHandoffListsIt() throws IOException {
        var capture = new WorkPlaceScope.Copy(UUID.fromString("5d4c3b2a-1f0e-4d9c-8b7a-6f5e4d3c2b1a"), 1);
        var staged = new WorkPlaceScope.Copy(UUID.fromString("1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d"), 0);
        var replay = ComposerReplay.basis(new JsonMapper().readTree("{\"scenario\": \"pull-request\"}"));
        var base = WorkPlaceShadowComparisonTest.sealed(
                replay.inputs(), replay.admission(), List.of("FILE_NOTE", "LINE_NOTE"));
        var everyPractice = new HashMap<String, List<WorkPlaceScope.Copy>>();
        base.results()
                .forEach(result -> everyPractice.put(result.path("practiceSlug").asString(), List.of(staged)));
        var scoped = WorkPlaceScope.of(new WorkPlaceScope.Sealed(
                        base.basis(),
                        base.results(),
                        base.capturedSources(),
                        base.assignedPractices(),
                        base.onWorkCopyForms(),
                        capture,
                        everyPractice,
                        base.stagedExpiresAt(),
                        base.sealedAt(),
                        base.occasionExpiresAt()))
                .orElseThrow();
        assertThat(scoped.payload().path("copies").get(0).path("copyId").asString())
                .as("the staged copy comes first")
                .isEqualTo(staged.copyId().toString());
        var handoff = mock(WorkPlaceHandoffRow.class);
        when(handoff.getJobId()).thenReturn(JOB);
        when(handoff.getPayload()).thenReturn(scoped.payload());
        when(handoff.getPayloadDigest()).thenReturn(scoped.digest());
        when(handoffs.findByWorkspaceIdAndReviewIdAndProducerAndExpiresAtAfter(
                        eq(WORKSPACE), eq(REVIEW), eq(WorkPlaceHandoffRow.Producer.COMPOSER), any()))
                .thenReturn(Optional.of(handoff));
        var job = new ReviewJob();
        job.setId(JOB);
        job.setReviewId(REVIEW);
        RuntimeJobTestData.initialize(job, WORKSPACE);
        job.setAdmissionAttempt(2);
        job.setAdmissionDigest("admission");
        when(jobs.findByIdAndWorkspaceId(eq(JOB), anyLong())).thenReturn(Optional.of(job));
        when(receipts.indexLateRead(any(), any(), any()))
                .thenThrow(new EvidenceReceipts.CopyUnavailableException("stopped after the identity"));

        assertThat(adapter.prompt(SEALED)).isEmpty();
        verify(receipts)
                .indexLateRead(
                        argThat((ResultAdmissionService.AdmissionIdentity identity) ->
                                identity.attempt() == capture.attempt()),
                        any(),
                        any());

        when(jobs.admittedAttempt(JOB, WORKSPACE, REVIEW, "admission")).thenReturn(Optional.of(2));
        when(receipts.vouchesForOriginalCopy(any(), eq(JOB), eq(WORKSPACE), anyInt()))
                .thenReturn(true);
        assertThat(adapter.vouches(SEALED)).isTrue();
        verify(receipts).vouchesForOriginalCopy(capture.copyId(), JOB, WORKSPACE, capture.attempt());
        verify(receipts).vouchesForOriginalCopy(staged.copyId(), JOB, WORKSPACE, staged.attempt());
    }

    private static AdmittedResultSnapshot result(ResultOutcome outcome) {
        var candidate = mock(ResultCandidate.class);
        when(candidate.outcome()).thenReturn(outcome);
        return new AdmittedResultSnapshot(UUID.randomUUID(), candidate, List.of());
    }

    /** Each step of the draft's preparation that refuses the answer gives its own code. */
    @Test
    void shouldNameThePreparationStepThatRefusedTheAnswer() {
        assertThat(WorkPlaceCompositionsAdapter.preparationRefusal(
                        new FeedbackTextRefusedException(FeedbackDestination.ON_WORK, "rule", "summary")))
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.TEXT_REFUSED);
        assertThat(WorkPlaceCompositionsAdapter.preparationRefusal(new AdmissionConflictException()))
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.ADMISSION_CONFLICT);
        assertThat(WorkPlaceCompositionsAdapter.preparationRefusal(
                        new EvidenceReceipts.CopyUnavailableException("gone")))
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.COPY_UNAVAILABLE);
    }

    /**
     * A refused text is asked for again. One that edits an earlier comment is not: without {@code editOf} the next answer
     * would post a new comment beside it.
     */
    @Test
    void shouldLetTheMentorCorrectARefusedTextButNotARefusedEdit() {
        var text = MAPPER.createObjectNode().put("summary", "Ask @someone.");
        var errors = List.of("The summary has a mention");

        assertThat(WorkPlaceComposer.refused(text, WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID, errors)
                        .correctable())
                .isTrue();
        assertThat(WorkPlaceComposer.refused(text, WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED, errors)
                        .correctable())
                .isFalse();
        assertThat(WorkPlaceComposer.refused(
                                text.put("editOf", "an earlier comment"),
                                WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID,
                                errors)
                        .correctable())
                .isFalse();
    }

    /** An unresolved delivery names the refusal even when another piece's history also changed. */
    @Test
    void shouldNameThePublicationStepThatRefusedTheAnswer() {
        assertThat(WorkPlaceCompositionsAdapter.publicationRefusal(List.of(FeedbackStopReason.PUBLIC_HISTORY_CHANGED)))
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED);
        assertThat(WorkPlaceCompositionsAdapter.publicationRefusal(List.of(
                        FeedbackStopReason.PUBLIC_HISTORY_CHANGED, FeedbackStopReason.PUBLIC_DELIVERY_UNRESOLVED)))
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.PUBLIC_DELIVERY_UNRESOLVED);
    }
}
