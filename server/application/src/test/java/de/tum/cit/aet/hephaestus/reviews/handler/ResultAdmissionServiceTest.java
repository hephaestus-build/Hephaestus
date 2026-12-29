package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class ResultAdmissionServiceTest extends BaseUnitTest {
    private final BoardReviewSeal boardSeal = mock(BoardReviewSeal.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private static final UUID LEASE = UUID.fromString("fafb277e-9c90-58ff-9167-1f1b3b0dce88");

    private final JsonMapper mapper = new JsonMapper();
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewJobOutput output = mock(ReviewJobOutput.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final ReviewAssignmentStore members = mock(ReviewAssignmentStore.class);
    private final ReviewWriteGuard writeGuard = mock(ReviewWriteGuard.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ReviewJob job = RuntimeReviewTestData.job();
    private ResultAdmissionService service;
    private ReviewCompletion completion;
    private final ReviewItemRepository items = mock(ReviewItemRepository.class);
    private final ResultRepository results = mock(ResultRepository.class);

    @BeforeEach
    void setup() {
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient().when(boardSeal.holdBoard(anyLong(), any())).thenReturn(BoardReviewSeal.BoardHold.NONE);
        completion = spy(
                new ReviewCompletion(output, items, results, members, assignments, receipts, mapper, jobs, boardSeal));
        service =
                new ResultAdmissionService(jobs, assignments, receipts, mapper, manager, writeGuard, completion, runs);
        lenient().when(jobs.databaseClock()).thenAnswer(call -> Instant.now());
        lenient().when(members.endedPractices(anyLong(), any(), any())).thenReturn(Set.of(31L));
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setRunId(LEASE);
        job.setCapture(mapper.createObjectNode());
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenReturn(Optional.of(job));
        when(jobs.findCall(job.getId(), 1L)).thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
        when(jobs.findByIdAndWorkspaceIdForUpdate(job.getId(), 1)).thenReturn(Optional.of(job));
        when(jobs.databaseClock()).thenReturn(Instant.now());
    }

    private ResultAdmissionService.AdmissionIdentity identity() {
        return new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 0, LEASE);
    }

    @Test
    void shouldCheckAndSaveOnceWhenTheHostRepeatsTheSameAnswer() {
        var assignment = sealable();
        var body = mapper.createObjectNode().put("result", "first");
        var member = ReviewItem.builder()
                .workspaceId(1L)
                .jobId(job.getId())
                .state(ReviewItemState.LISTED)
                .build();
        var copy = UUID.randomUUID();
        when(items.lockAssignment(
                        1L,
                        job.getReviewId(),
                        assignment.id().practiceId(),
                        assignment.id().itemId()))
                .thenReturn(Optional.of(member));
        when(receipts.completeReceipt(identity())).thenReturn(Optional.of(copy));
        when(receipts.holdVouchingReceipt(identity(), copy)).thenReturn(true);
        when(assignments.admissible(job)).thenReturn(List.of(assignment));
        when(receipts.vouchesForLiveAttempt(identity())).thenReturn(true);
        var checked = new AtomicInteger();
        var attempt = identity();
        service.saveAnswer(attempt, assignment.practiceSlug(), body, () -> {}, (owned, pinned) -> {
            checked.incrementAndGet();
            return new ResultAdmissionService.PracticeEnd(
                    List.of(), ReviewStopReason.WORKFLOW_FAILED, "Fix the workflow.");
        });
        member.withhold("WORKFLOW_FAILED");
        service.saveAnswer(attempt, assignment.practiceSlug(), body, () -> {}, (owned, pinned) -> {
            throw new AssertionError("A repeat must not check or save a second answer");
        });
        assertThat(checked.get()).isOne();
        assertThatThrownBy(() -> service.saveAnswer(
                        attempt, assignment.practiceSlug(), body.put("result", "other"), () -> {}, (owned, pinned) -> {
                            throw new AssertionError();
                        }))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(
                                ((ResponseStatusException) e).getStatusCode().value())
                        .isEqualTo(409));
    }

    @Test
    void shouldKeepTheAttemptWhenThePersonOfOnePracticeLeftTheReview() {
        var assignment = sealable();
        var member = ReviewItem.builder()
                .workspaceId(1L)
                .jobId(job.getId())
                .state(ReviewItemState.LISTED)
                .build();
        var copy = UUID.randomUUID();
        when(items.lockAssignment(
                        1L,
                        job.getReviewId(),
                        assignment.id().practiceId(),
                        assignment.id().itemId()))
                .thenReturn(Optional.of(member));
        when(receipts.completeReceipt(identity())).thenReturn(Optional.of(copy));
        when(receipts.holdVouchingReceipt(identity(), copy)).thenReturn(true);
        when(receipts.vouchesForLiveAttempt(identity())).thenReturn(true);
        when(assignments.admissible(job)).thenReturn(List.of(assignment));
        when(output.save(any(), any()))
                .thenReturn(new AdmissionReceipt(
                        List.of(),
                        List.of(new WithheldItem(
                                assignment.id().practiceId(), assignment.id().itemId(), "ROLE_UNAVAILABLE"))));

        service.saveAnswer(
                identity(),
                assignment.practiceSlug(),
                mapper.createObjectNode(),
                () -> {},
                (owned, pinned) -> new ResultAdmissionService.PracticeEnd(List.of(), null, null));

        assertThat(member.getDetail()).isNotNull();
        assertThat(Objects.requireNonNull(job.getCapture())
                        .path("answerAttempt")
                        .isIntegralNumber())
                .isTrue();
    }

    @Test
    void readsOnlyAnOpenAnswerWithALiveCopyAndConsentingWriters() {
        var attempt = identity();
        when(receipts.vouchesForLiveAttempt(attempt)).thenReturn(true, false, true);
        when(receipts.writerRefusesAi(job.getId(), 1, 0)).thenReturn(false, true, false);

        UUID id = service.readAnswer(attempt, ReviewJob::getId);
        assertThat(id).isEqualTo(job.getId());
        assertThatThrownBy(() -> service.readAnswer(attempt, ReviewJob::getId))
                .as("the copy expired")
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        assertThatThrownBy(() -> service.readAnswer(attempt, ReviewJob::getId))
                .as("a writer withdrew consent")
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("sealed");
        assertThatThrownBy(() -> service.readAnswer(attempt, ReviewJob::getId))
                .as("the answer is final")
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
    }

    @Test
    void refusesToSaveOrFinishAfterAWriterWithdrewConsent() {
        var attempt = identity();
        when(receipts.vouchesForLiveAttempt(attempt)).thenReturn(true);
        when(receipts.writerRefusesAiHeld(job.getId(), 1, 0)).thenReturn(true);

        assertThatThrownBy(() -> service.saveAnswer(
                        attempt, "clear-names", mapper.createObjectNode(), () -> {}, (owned, pinned) -> {
                            throw new AssertionError("The host must not receive the review");
                        }))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        assertThatThrownBy(() -> service.finishAnswers(attempt, () -> {}, ignored -> false, completed -> {
                    throw new AssertionError("The host must not receive the review");
                }))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        assertThat(job.getAdmissionDigest()).isNull();
    }

    @Test
    void refusesASaveFromAnOldAttempt() {
        var old = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 1, LEASE);
        assertThatThrownBy(() ->
                        service.saveAnswer(old, "clear-names", mapper.createObjectNode(), () -> {}, (owned, pinned) -> {
                            throw new AssertionError();
                        }))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
    }

    @Test
    void endAfterRestartAdoptsWritersAcrossAttemptsOnce() {
        sealable();
        var copy = UUID.randomUUID();
        var saved = ReviewItem.builder()
                .state(ReviewItemState.JUDGED)
                .evidenceCopyId(copy)
                .detail(mapper.createObjectNode().put("answerDigest", "saved"))
                .build();
        when(items.findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(1, job.getReviewId(), job.getId()))
                .thenReturn(List.of(saved));
        service.seal(identity(), sealRequest());
        service.seal(identity(), sealRequest());
        verify(receipts).adoptWriters(identity(), Set.of(copy));
    }

    @Test
    void savedCopiesComeFromFinishedItemsEvenAfterTheJobCapturedAgain() {
        var judged = UUID.randomUUID();
        var tried = UUID.randomUUID();
        var current = UUID.randomUUID();
        ReflectionTestUtils.setField(job, "evidenceCopyId", current);
        when(items.findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(1, job.getReviewId(), job.getId()))
                .thenReturn(List.of(
                        ReviewItem.builder()
                                .state(ReviewItemState.JUDGED)
                                .evidenceCopyId(judged)
                                .build(),
                        ReviewItem.builder()
                                .state(ReviewItemState.TRIED)
                                .evidenceCopyId(tried)
                                .build(),
                        ReviewItem.builder()
                                .state(ReviewItemState.LISTED)
                                .evidenceCopyId(current)
                                .build(),
                        ReviewItem.builder()
                                .state(ReviewItemState.WITHHELD)
                                .evidenceCopyId(current)
                                .build()));

        assertThat(completion.savedCopies(job)).containsExactlyInAnyOrder(judged, tried);
    }

    @Test
    void shouldIncludeTheCopyOfAnApplicabilityResultAdmittedDuringSeal() {
        sealable();
        var copy = UUID.randomUUID();
        var saved = new ArrayList<ReviewItem>();
        when(items.findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(1, job.getReviewId(), job.getId()))
                .thenReturn(saved);
        doAnswer(_ -> {
                    saved.add(ReviewItem.builder()
                            .state(ReviewItemState.JUDGED)
                            .evidenceCopyId(copy)
                            .detail(mapper.createObjectNode().put("admissionAttempt", 0))
                            .build());
                    return null;
                })
                .when(output)
                .applicability(job);

        service.seal(identity(), sealRequest());

        verify(receipts).adoptWriters(identity(), Set.of(copy));
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewItemState.class,
            names = {"JUDGED", "TRIED"})
    void shouldRefuseToReadSavedCopiesWhenAFinishedPracticeHasNoCopy(ReviewItemState state) {
        when(items.findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(1, job.getReviewId(), job.getId()))
                .thenReturn(List.of(ReviewItem.builder().state(state).build()));

        assertThatThrownBy(() -> completion.savedCopies(job))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("A judged or tried review item has no evidence copy.");
    }

    @Test
    void shouldSyncTheBasisSourcesWithNoTransactionBeforeAPackageIsPublished() {
        var basis = UUID.randomUUID();

        assertThatThrownBy(() -> answers.publishPackage(
                        identity(), new FeedbackPackage(List.of(basis), List.of(), false, null, null)))
                .isInstanceOf(AdmissionConflictException.class);

        var order = inOrder(assignments, manager);
        order.verify(assignments).syncBasis(1L, List.of(basis));
        order.verify(manager).getTransaction(any());
    }

    @Test
    void shouldNotSyncWhenAPackageIsOnlyChecked() {
        assertThatThrownBy(() -> answers.checkPackage(
                        identity(), new FeedbackPackage(List.of(UUID.randomUUID()), List.of(), false, null, null)))
                .isInstanceOf(AdmissionConflictException.class);

        verify(assignments, never()).syncBasis(anyLong(), any());
    }

    @Test
    void shouldAcceptALiveDatabaseLeaseWhenTheServerClockIsAhead() {
        var databaseNow = Instant.now().minusSeconds(7200);
        when(jobs.databaseClock()).thenReturn(databaseNow);

        assertThat(service.ownedJob(identity())).isSameAs(job);
    }

    @Test
    void shouldRejectAnAttemptWhoseRunLeaseExpiredOnTheDatabaseClock() {
        // The run's fence refuses a lease that its database clock has passed, whatever the server's clock says.
        doThrow(new StaleRunException(new AgentRunFence(LEASE, 1, 1)))
                .when(runs)
                .requireCurrent(any());

        assertThatThrownBy(() -> service.ownedJob(identity()))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
    }

    @Test
    void shouldKeepAdmissionIdempotentAndRejectChangedPayload() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        var request = new SealResultsRequestDTO(3, job.getReviewId(), job.getId(), 0);
        var writes = new AtomicInteger();
        when(completion.receipt(job)).thenAnswer(call -> {
            writes.incrementAndGet();
            return new AdmissionReceipt(List.of(), List.of());
        });
        service.seal(identity(), request);
        service.seal(identity(), request);
        assertThat(writes.get()).isEqualTo(1);
        job.setAdmissionDigest("another-payload");
        assertThatThrownBy(() -> service.seal(identity(), request)).isInstanceOf(AdmissionConflictException.class);
    }

    private void submittedVersionEnded() {
        when(writeGuard.holdsEndedVersion(1, job.getReviewId())).thenReturn(true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"finishUnmeasured", "sealIfComplete", "finishInterrupted"})
    void shouldRecordTheWithheldPracticesWhenTheSubmittedVersionEnded(String seal) {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.load(job)).thenReturn(List.of(assignment));
        submittedVersionEnded();
        when(assignments.withholdEndedVersion(job))
                .thenReturn(List.of(new WithheldItem(
                        assignment.id().practiceId(), assignment.id().itemId(), "VERSION_UNAVAILABLE")));

        switch (seal) {
            case "finishUnmeasured" -> service.finishUnmeasured(identity(), ignored -> false);
            case "sealIfComplete" ->
                assertThat(service.sealIfComplete(identity())).isTrue();
            default -> service.finishInterrupted(identity(), ReviewStopReason.TIMED_OUT);
        }

        assertThat(ResultAdmissionService.isAdmitted(job)).isTrue();
        var capture = Objects.requireNonNull(job.getCapture());
        assertThat(capture.path("withheld").get(0).path("reason").asString()).isEqualTo("VERSION_UNAVAILABLE");
        var order = inOrder(writeGuard);
        order.verify(writeGuard).holdsEndedVersion(1, job.getReviewId());
        order.verify(writeGuard).lock(1, job.getReviewId());
        verifyNoInteractions(output);
        verify(boardSeal, never()).handOff(any());
        verify(members, never()).fail(anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldKeepARepeatedSealWhenTheSubmittedVersionEndedSince() {
        sealable();
        when(completion.receipt(job)).thenReturn(new AdmissionReceipt(List.of(), List.of()));
        service.finishUnmeasured(identity(), ignored -> false);
        var admitted = Objects.requireNonNull(job.getCapture()).deepCopy();
        submittedVersionEnded();

        service.finishUnmeasured(identity(), ignored -> false);

        assertThat(job.getCapture()).isEqualTo(admitted);
        verify(assignments, never()).withholdEndedVersion(any());
    }

    private ReviewAssignmentSnapshot sealable() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        return assignment;
    }

    private SealResultsRequestDTO sealRequest() {
        return new SealResultsRequestDTO(SandboxLayout.PRACTICE_CONTRACT_VERSION, job.getReviewId(), job.getId(), 0);
    }

    @Test
    void shouldRefuseToSealWhenAnAssignmentIsStillOpen() {
        var assignment = sealable();
        when(assignments.open(job)).thenReturn(List.of(assignment));
        // A seal that ignored the open assignment would succeed, so the test fails as a missing conflict.
        lenient().when(completion.receipt(job)).thenReturn(new AdmissionReceipt(List.of(), List.of()));

        assertThatThrownBy(() -> service.seal(identity(), sealRequest()))
                .isInstanceOf(AdmissionConflictException.class);

        assertThat(ResultAdmissionService.isAdmitted(job)).isFalse();
        verify(completion, never()).receipt(any());
    }

    @Test
    void shouldRefuseAReplayedSealWhenTheJobContinuesAnEarlierAttempt() {
        sealable();
        ReflectionTestUtils.setField(job, "attempt", 1);
        var continuing = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 1, LEASE);
        var request =
                new SealResultsRequestDTO(SandboxLayout.PRACTICE_CONTRACT_VERSION, job.getReviewId(), job.getId(), 1);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest(ProvenanceDigest.sha256Hex(mapper.writeValueAsBytes(request)));

        assertThatThrownBy(() -> service.seal(continuing, request)).isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldCarryTheReasonInTheResponseWhenTheSealWithholdsAnItem() {
        sealable();
        when(completion.receipt(job))
                .thenReturn(new AdmissionReceipt(List.of(), List.of(new WithheldItem(31, 2, "quote_unverified"))));

        var sealed = service.seal(identity(), sealRequest());

        var withheld = Objects.requireNonNull(sealed.getCapture()).path("withheld");
        assertThat(withheld.values()).singleElement().satisfies(item -> {
            assertThat(item.path("practiceSlug").asString()).isEqualTo("clear-names");
            assertThat(item.path("itemId").asString()).isEqualTo("2");
            assertThat(item.path("reason").asString()).isEqualTo("quote_unverified");
        });
    }

    @Test
    void shouldLogEachWithheldPracticeByItsIdAndReasonCodeOnlyOnceTheSealCommits() {
        sealable();
        when(completion.receipt(job))
                .thenReturn(new AdmissionReceipt(List.of(), List.of(new WithheldItem(31, 2, "quote_unverified"))));
        Logger logger = (Logger) LoggerFactory.getLogger(ResultAdmissionService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.seal(identity(), sealRequest());
            assertThat(appender.list)
                    .noneMatch(event -> "practice_review.result.withheld"
                            .equals(keyValues(event).get("event.name")));
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            logger.detachAppender(appender);
        }

        var withheld = appender.list.stream()
                .map(event -> Map.entry(event, keyValues(event)))
                .filter(event -> "practice_review.result.withheld"
                        .equals(event.getValue().get("event.name")))
                .toList();
        assertThat(withheld).singleElement().satisfies(event -> {
            assertThat(event.getKey().getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getKey().getFormattedMessage()).isEqualTo("A practice ended without an admitted result");
            assertThat(event.getValue())
                    .containsOnly(
                            Map.entry("event.name", "practice_review.result.withheld"),
                            Map.entry("review.id", job.getReviewId()),
                            Map.entry("job.id", job.getId()),
                            Map.entry("job.attempt", 0),
                            Map.entry("practice.id", 31L),
                            Map.entry("review.withheld.reason", "quote_unverified"));
        });
    }

    private static Map<String, Object> keyValues(ILoggingEvent event) {
        var pairs = event.getKeyValuePairs();
        return pairs == null
                ? Map.of()
                : pairs.stream().collect(Collectors.toMap(pair -> pair.key, pair -> pair.value));
    }

    @Test
    void shouldNotSealAgainWhenTheRetryFindsTheJobAdmitted() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");

        assertThat(service.sealIfComplete(identity())).isFalse();

        verify(completion, never()).receipt(any());
    }

    /**
     * An attempt that left a practice open does not seal, however the review's sources moved since: the open practice
     * runs in the next attempt, and that attempt's start withholds it if its own sources moved.
     */
    @Test
    void shouldNotSealTheRetryWhileACurrentPracticeIsStillOpen() {
        var assignment = sealable();
        when(assignments.open(job)).thenReturn(List.of(assignment));

        assertThat(service.sealIfComplete(identity())).isFalse();

        verify(members, never()).fail(anyLong(), any(), any(), any(), any());
        verify(completion, never()).receipt(any());
        assertThat(ResultAdmissionService.isAdmitted(job)).isFalse();
        assertThat(Objects.requireNonNull(job.getCapture()).path("nonResults").isMissingNode())
                .isTrue();
    }

    @Test
    void shouldSealTheRetryWhenEveryCurrentPracticeEnded() {
        sealable();
        when(completion.receipt(job)).thenReturn(new AdmissionReceipt(List.of(), List.of()));

        assertThat(service.sealIfComplete(identity())).isTrue();

        assertThat(ResultAdmissionService.isAdmitted(job)).isTrue();
    }
}
