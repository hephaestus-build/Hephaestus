package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWorkspaceDirectory;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.UnreadReason;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.StepDetails;
import de.tum.cit.aet.hephaestus.context.evidence.UnreadEvidence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewCallDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RunHistoryTest {
    private static final String STEP = "b".repeat(64);
    private final UUID run = UUID.randomUUID();
    private final UUID review = UUID.randomUUID();
    private final RunHistory.Reader reader = RunHistory.Reader.of(9, PersonActFixture.self(8), null, () -> true);
    private final ReviewRequestTransactions transactions = mock(ReviewRequestTransactions.class);
    private final ReviewRunRepository runs = mock(ReviewRunRepository.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final McpWorkspaceDirectory access = mock(McpWorkspaceDirectory.class);
    private final PinnedEvidence evidence = mock(PinnedEvidence.class);
    private final UnreadEvidence unreadEvidence = mock(UnreadEvidence.class);
    private final StepDetails details = mock(StepDetails.class);
    private final RunHistoryRepository repository = mock(RunHistoryRepository.class);
    private final SavedTrialInputs trials = mock(SavedTrialInputs.class);
    private final ReviewTargetRepository targets = mock(ReviewTargetRepository.class);
    private final StandingWorkspaceAccess workspace = mock(StandingWorkspaceAccess.class);
    private final ReviewLiveQueryService live = mock(ReviewLiveQueryService.class);
    private final CheckRepository checks = mock(CheckRepository.class);
    private final EvidenceAuthorization authorization = mock(EvidenceAuthorization.class);
    private final WorkReadAccess work = mock(WorkReadAccess.class);
    private final OpenWork open = mock(OpenWork.class);
    private final RunHistory history = new RunHistory(
            transactions,
            runs,
            repository,
            access,
            details,
            checks,
            authorization,
            new RunReaders(runs, targets, reviews, workspace, access, live, trials, work, evidence, transactions, open),
            unreadEvidence);

    private void assigned(ReviewAudience audience, ReviewKind kind) {
        var row = Review.builder()
                .workspaceId(9)
                .id(review)
                .requestedById(8L)
                .audience(audience)
                .kind(kind)
                .itemId(100L)
                .runtimePin(RuntimeProtocol.object())
                .build();
        when(reviews.findByIdAndWorkspaceId(review, 9)).thenReturn(Optional.of(row));
    }

    @BeforeEach
    void prepare() {
        when(transactions.writeOfWorkspace(anyLong(), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(open.opens(eq(9L), any(), eq(100L))).thenReturn(true);
        when(runs.review(9, run)).thenReturn(Optional.of(review));
        assigned(ReviewAudience.OPERATIONAL, ReviewKind.ITEM);
        when(access.hasAdminMembership(8, 9)).thenReturn(true);
        var event = RuntimeProtocol.object();
        event.putObject("progress")
                .putObject("detail")
                .put("id", STEP)
                .put("digest", CanonicalDigest.sha256Hex("original"));
        when(runs.step(9, run, STEP)).thenReturn(Optional.of(new RunEvent(9, run, 1, "hash", event)));
        when(evidence.availability(any(), eq(review), eq(run), any(), eq(8L))).thenReturn("available");
    }

    private void respond(String text) {
        respond("available", text);
    }

    private void respond(String state, @Nullable String text) {
        when(details.detail(any(), eq(review), eq(run), any(), eq(STEP), anyString(), eq(8L)))
                .thenReturn(new StepDetails.Detail(state, text));
    }

    private void verifyNothingRead() {
        verify(details, never()).detail(any(), any(), any(), any(), anyString(), anyString(), anyLong());
    }

    @Test
    void shouldGiveAContinuingRunOnlyAFinishedStepThatTheEarlierRunMayStillRead() {
        var event = RuntimeProtocol.object();
        var progress = event.putObject("progress").put("state", "finished");
        progress.putObject("detail").put("id", STEP).put("digest", "d".repeat(64));
        when(runs.step(9, run, STEP)).thenReturn(Optional.of(new RunEvent(9, run, 1, "hash", event)));
        assertThat(history.finishedStep(9, run, ReviewAudience.OPERATIONAL, STEP))
                .isEmpty();
        when(evidence.permits(any(), eq(review), eq(run), any())).thenReturn(true);
        assertThat(history.finishedStep(9, run, ReviewAudience.OPERATIONAL, STEP))
                .hasValueSatisfying(step -> assertThat(step.digest()).isEqualTo("d".repeat(64)));
        assertThat(history.finishedStep(9, run, ReviewAudience.PERSONAL, STEP)).isEmpty();
        progress.put("state", "failed");
        assertThat(history.finishedStep(9, run, ReviewAudience.OPERATIONAL, STEP))
                .isEmpty();
    }

    @Test
    void shouldReturnOnlyTheOriginalBytesWhenTheReferenceIsCurrent() {
        respond("original");
        assertThat(history.step(reader, run, STEP)).isEqualTo(new RunDetailDTO("available", "original"));
        for (var state : List.of("expired", "deleted", "unavailable")) {
            respond(state, null);
            assertThat(history.step(reader, run, STEP)).isEqualTo(new RunDetailDTO(state, null));
        }
        when(details.detail(any(), any(), any(), any(), anyString(), anyString(), anyLong()))
                .thenThrow(new IllegalStateException("bucket"));
        assertThat(history.step(reader, run, STEP)).isEqualTo(new RunDetailDTO("unavailable", null));
    }

    @Test
    void shouldOpenARejectedAnswerOnlyAfterCheckingItsReferenceAndReader() {
        var value = """
            {"failure":{"reason":"Invalid line","field":"problems[0].line","answer":"rejected text"}}
            """;
        var event = RuntimeProtocol.object();
        event.putObject("progress")
                .put("state", "failed")
                .putObject("detail")
                .put("id", STEP)
                .put("digest", CanonicalDigest.sha256Hex(value));
        when(runs.step(9, run, STEP)).thenReturn(Optional.of(new RunEvent(9, run, 1, "hash", event)));
        respond(value);
        assertThat(history.step(reader, run, STEP).failure())
                .isEqualTo(new RunFailureDTO("Invalid line", "problems[0].line", "rejected text"));
        when(access.hasAdminMembership(8, 9)).thenReturn(true, false);
        assertThatThrownBy(() -> history.step(reader, run, STEP)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldWithholdDetailWhenTheReaderLosesAccessDuringTheRead() {
        respond("original");
        when(access.hasAdminMembership(8, 9)).thenReturn(true, false);
        assertThatThrownBy(() -> history.step(reader, run, STEP)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldRefuseForeignOrUnrecordedStepsAndPrivateContentBeforeReadingTheRuntime() {
        assertThatThrownBy(() -> history.step(reader, UUID.randomUUID(), STEP))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> history.step(reader, run, "a".repeat(64))).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> history.step(reader, run, "../")).isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> history.events(reader, run, "-1", 1)).isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> history.events(reader, run, null, 101)).isInstanceOf(InvalidInputException.class);
        assigned(ReviewAudience.PERSONAL, ReviewKind.ITEM);
        assertThatThrownBy(() -> history.step(reader, run, STEP)).isInstanceOf(EntityNotFoundException.class);
        assigned(ReviewAudience.BOARD, ReviewKind.ITEM);
        assertThatThrownBy(() -> history.step(reader, run, STEP)).isInstanceOf(EntityNotFoundException.class);
        assigned(ReviewAudience.OPERATIONAL, ReviewKind.TRIAL);
        assertThatThrownBy(() ->
                        history.step(RunHistory.Reader.of(9, PersonActFixture.self(8), null, () -> false), run, STEP))
                .isInstanceOf(EntityNotFoundException.class);
        verifyNothingRead();
    }

    @Test
    void shouldRequireThePersonalReaderToOwnEveryTargetAndStillSeeAllPractices() {
        assigned(ReviewAudience.PERSONAL, ReviewKind.ITEM);
        var personal = RunHistory.Reader.of(9, PersonActFixture.self(8), review, () -> false);
        when(workspace.isMember(9, 8)).thenReturn(true);
        var shown = new ReviewLiveQueryService.OwnState(mock(ReviewLiveDTO.class), Set.of(10L));
        when(live.requireOwn(9, 100, review, 8)).thenReturn(shown);
        var target = mock(ReviewTarget.class);
        when(target.getRunId()).thenReturn(run);
        when(target.getPerson()).thenReturn(8L);
        when(target.getPracticeId()).thenReturn(10L);
        var sibling = mock(ReviewTarget.class);
        when(sibling.getRunId()).thenReturn(run);
        when(sibling.getPerson()).thenReturn(7L);
        when(targets.findByWorkspaceIdAndReviewIdOrderById(9, review)).thenReturn(List.of(target, sibling));
        assertThatThrownBy(() -> history.step(personal, run, STEP)).isInstanceOf(EntityNotFoundException.class);
        when(sibling.getPerson()).thenReturn(8L);
        when(sibling.getPracticeId()).thenReturn(11L);
        assertThatThrownBy(() -> history.step(personal, run, STEP)).isInstanceOf(EntityNotFoundException.class);
        verifyNothingRead();
        when(targets.findByWorkspaceIdAndReviewIdOrderById(9, review)).thenReturn(List.of(target));
        respond("original");
        assertThat(history.step(personal, run, STEP)).isEqualTo(new RunDetailDTO("available", "original"));
        when(workspace.isMember(9, 8)).thenReturn(false);
        assertThatThrownBy(() -> history.step(personal, run, STEP)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldNeverExposeResultQuotesHiddenByTheOperatorEvidenceCheck() {
        var target = UUID.randomUUID();
        var id = UUID.randomUUID();
        var check = ReviewCheck.builder().id(id).reviewId(review).workspaceId(9).build();
        when(repository.closure(9, run, target))
                .thenReturn(Optional.of(new RunHistoryRepository.Closure(id, "quotes")));
        when(checks.findForStaff(id, 9)).thenReturn(Optional.of(check));
        when(authorization.permits(9, check, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .thenReturn(true, false);
        assertThat(history.evidence(reader, run, target)).isEqualTo(new RunDetailDTO("available", "quotes"));
        assertThat(history.evidence(reader, run, target)).isEqualTo(new RunDetailDTO("unavailable", null));
    }

    @Test
    void shouldReportTombstonesWhenTheOriginalPinHasExpiredOrWasDeleted() {
        when(evidence.availability(any(), eq(review), eq(run), any(), eq(8L))).thenReturn("expired", "deleted");
        assertThat(history.step(reader, run, STEP)).isEqualTo(new RunDetailDTO("expired", null));
        assertThat(history.step(reader, run, STEP)).isEqualTo(new RunDetailDTO("deleted", null));
        verifyNothingRead();
    }

    @Test
    void shouldNameExpiryAndErasureAfterTheEventsOfTheRunAreGone() {
        var row = Review.builder()
                .workspaceId(9)
                .id(review)
                .requestedById(8L)
                .audience(ReviewAudience.OPERATIONAL)
                .kind(ReviewKind.ITEM)
                .itemId(100L)
                .build();
        when(reviews.findByIdAndWorkspaceId(review, 9)).thenReturn(Optional.of(row));
        when(runs.step(9, run, STEP)).thenReturn(Optional.empty());
        assertThat(history.step(reader, run, STEP)).isEqualTo(new RunDetailDTO("unavailable", null));
        var recorded =
                new ReviewRun(9, review, RuntimeProtocol.object(), RuntimeProtocol.object(), null, Instant.EPOCH);
        recorded.record(1, "finished", Instant.EPOCH);
        when(runs.findByWorkspaceIdAndRunId(9, run)).thenReturn(Optional.of(recorded));
        assertThat(history.step(reader, run, STEP)).isEqualTo(new RunDetailDTO("deleted", null));
        row.setRuntimeManifestId(UUID.randomUUID());
        assertThat(history.step(reader, run, STEP)).isEqualTo(new RunDetailDTO("expired", null));
        assertThat(history.evidence(reader, run, UUID.randomUUID())).isEqualTo(new RunDetailDTO("expired", null));
    }

    @Test
    void shouldDemandCurrentTrialAuthorityAgainBeforeReturningTheTrace() {
        assigned(ReviewAudience.OPERATIONAL, ReviewKind.TRIAL);
        when(trials.available(any())).thenReturn(true);
        var grant = new AtomicBoolean(true);
        var trial = RunHistory.Reader.of(9, PersonActFixture.self(8), null, () -> grant.getAndSet(false));
        respond("original");
        assertThatThrownBy(() -> history.step(trial, run, STEP)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldShowNothingOfTheRunToAPersonWhoCannotOpenItsWorkNow() {
        var call = UUID.randomUUID();
        when(repository.calls(eq(9L), eq(review), any())).thenReturn(List.of(attempt(call)));
        respond("original");
        when(open.opens(eq(9L), any(), eq(100L))).thenReturn(false);

        assertThatThrownBy(() -> history.events(reader, run, null, 1)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> history.step(reader, run, STEP)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> history.evidence(reader, run, UUID.randomUUID()))
                .isInstanceOf(EntityNotFoundException.class);
        verifyNothingRead();
        assertThat(history.calls(reader, review))
                .singleElement()
                .satisfies(row -> assertThat(row.contentState()).isEqualTo(ReviewCallDTO.ContentState.HIDDEN));
        var hidden = history.call(reader, review, call).orElseThrow();
        assertThat(hidden.call().contentState()).isEqualTo(ReviewCallDTO.ContentState.HIDDEN);
        assertThat(hidden.answer()).isNull();
    }

    @Test
    void shouldWithholdTheStepWhenTheWorkClosesInItsToolDuringTheRead() {
        respond("original");
        when(open.opens(eq(9L), any(), eq(100L))).thenReturn(true, false);
        assertThatThrownBy(() -> history.step(reader, run, STEP)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldGiveAReaderWithoutARequestOnlyTheReadOfARun() {
        respond("original");
        var session = new RunHistory.Reader(9, 8, null, null, () -> true);
        assertThatThrownBy(() -> history.step(session, run, STEP)).isInstanceOf(EntityNotFoundException.class);
        assertThat(history.stepForRun(session, run, STEP)).isEqualTo(new RunDetailDTO("available", "original"));
    }

    @Test
    void shouldTellOnlyStaffWhichLinkedWorkTheReadCouldNotOpen() {
        var text = """
            {"kind":"read","input":{"op":"open","part":"issues"},"output":{}}
            """;
        kept(text);
        when(unreadEvidence.unread(any(), eq(review), eq(run), any(), eq("issues")))
                .thenReturn(List.of(new SourceOperations.Unread("acme/api#1", UnreadReason.NO_ACCESS)));
        assertThat(history.step(reader, run, STEP).unread())
                .containsExactly(new RunUnreadDTO("acme/api#1", UnreadReason.NO_ACCESS));
        assertThat(history.stepForRun(reader, run, STEP)).isEqualTo(new RunDetailDTO("available", text));
        respond("deleted", null);
        assertThat(history.step(reader, run, STEP)).isEqualTo(new RunDetailDTO("deleted", null));
        // The copy can go while the bucket answers. The reasons go with it.
        respond(text);
        when(unreadEvidence.unread(any(), eq(review), eq(run), any(), eq("issues")))
                .thenThrow(new SecurityException());
        assertThat(history.step(reader, run, STEP)).isEqualTo(new RunDetailDTO("unavailable", null));
    }

    private void kept(String text) {
        var event = RuntimeProtocol.object();
        event.putObject("progress").putObject("detail").put("id", STEP).put("digest", CanonicalDigest.sha256Hex(text));
        when(runs.step(9, run, STEP)).thenReturn(Optional.of(new RunEvent(9, run, 1, "hash", event)));
        respond(text);
    }

    private RunCall attempt(UUID id) {
        return new RunCall(
                id,
                run,
                "request",
                2,
                Instant.EPOCH,
                Instant.EPOCH,
                Instant.EPOCH.plusSeconds(5),
                "usable",
                "test",
                null,
                50,
                5,
                10,
                "check",
                STEP);
    }

    @Test
    void shouldLinkAnAttemptToItsOwnAuthorizedStepWithoutLoadingItsContents() {
        var id = UUID.randomUUID();
        var attempt = attempt(id);
        when(repository.calls(9, review, id)).thenReturn(List.of(attempt));
        when(repository.calls(9, review, null)).thenReturn(List.of(attempt));
        var row = history.calls(reader, review).getFirst();
        assertThat(row.id()).isEqualTo(id);
        assertThat(row.attempt()).isEqualTo(2);
        var detail = history.call(reader, review, id).orElseThrow();
        assertThat(detail.call()).isEqualTo(row);
        assertThat(detail.answer())
                .isEqualTo(RuntimeProtocol.object().put("run", run.toString()).put("detailId", STEP));
        when(evidence.availability(any(), eq(review), eq(run), any(), eq(8L))).thenReturn("expired");
        var hidden = history.call(reader, review, id).orElseThrow();
        assertThat(hidden.call().contentState()).isEqualTo(ReviewCallDTO.ContentState.HIDDEN);
        assertThat(hidden.answer()).isNull();
        verifyNothingRead();
    }

    @Test
    void shouldMeasureOverdueProgressFromTheScheduledWakeWhenWaiting() {
        var due = Instant.EPOCH.plusSeconds(3600);
        var active = new RunStatistics.Active(run, review, 50, true, Instant.EPOCH, due);
        assertThat(RunStatistics.ageSeconds(active, due.minusSeconds(1))).isZero();
        assertThat(RunStatistics.ageSeconds(active, due.plusSeconds(20))).isEqualTo(20);
    }

    @Test
    void shouldRejectDuplicateOrMalformedModelCallReferences() {
        var event = RuntimeProtocol.object().put("kind", "progress");
        var step = event.putObject("progress")
                .put("node", "check")
                .put("attempt", 1)
                .put("at", Instant.EPOCH.toString())
                .put("state", "finished")
                .put("operation", "agent");
        step.putArray("path").add("check");
        var calls = step.putArray("calls").add(STEP);
        RuntimeProtocol.event(event);
        calls.add(STEP);
        assertThatThrownBy(() -> RuntimeProtocol.event(event)).isInstanceOf(IllegalArgumentException.class);
        step.putArray("calls").add("invalid");
        assertThatThrownBy(() -> RuntimeProtocol.event(event)).isInstanceOf(IllegalArgumentException.class);
    }
}
