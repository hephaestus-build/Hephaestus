package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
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
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.context.AttemptFolderBusyException;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.RecordedManifest;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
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
    private AnswerAdmission answerAdmission;
    private ReviewCompletion completion;
    private final ReviewItemRepository items = mock(ReviewItemRepository.class);
    private final ResultRepository results = mock(ResultRepository.class);

    @BeforeEach
    void setup() {
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient()
                .when(receipts.readLiveCopy(any(), any()))
                .thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        lenient()
                .when(jobs.lockRunningAttempt(any(), anyLong(), any(), anyInt()))
                .thenAnswer(call -> {
                    var held = mock(ReviewJobRepository.AnswerHold.class);
                    lenient().when(held.getReviewId()).thenReturn(job.getReviewId());
                    lenient().when(held.getCopyId()).thenReturn(job.getEvidenceCopyId());
                    lenient().when(held.isAdmitted()).thenReturn(ResultAdmissionService.isAdmitted(job));
                    lenient().when(held.isCaptured()).thenReturn(job.getCapture() != null);
                    return Optional.of(held);
                });
        lenient()
                .when(jobs.recordAnswer(any(), anyLong(), any(), anyInt(), any(), any()))
                .thenReturn(1);
        lenient().when(boardSeal.holdBoard(anyLong(), any())).thenReturn(BoardReviewSeal.BoardHold.NONE);
        completion = spy(new ReviewCompletion(
                output,
                items,
                results,
                members,
                assignments,
                mapper,
                jobs,
                boardSeal,
                mock(ItemDescriptorRegistry.class),
                mock(OwnerScope.class)));
        service =
                new ResultAdmissionService(jobs, assignments, receipts, mapper, manager, writeGuard, completion, runs);
        answerAdmission =
                new AnswerAdmission(jobs, assignments, receipts, mapper, manager, writeGuard, completion, service);
        lenient().when(jobs.databaseClock()).thenAnswer(call -> Instant.now());
        lenient().when(members.endedPractices(anyLong(), any(), any())).thenReturn(Set.of(31L));
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setRunId(LEASE);
        job.setCapture(mapper.createObjectNode());
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenReturn(Optional.of(job));
        lenient()
                .when(assignments.review(job))
                .thenReturn(RuntimeReviewTestData.review(ReviewKind.TRIAL, RuntimeReviewTestData.assignment(5L, null)));
        lenient().when(jobs.findAnswerSnapshot(job.getId(), 1L)).thenReturn(Optional.of(job));
        when(jobs.findCall(job.getId(), 1L)).thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
        when(jobs.findByIdAndWorkspaceIdForUpdate(job.getId(), 1)).thenReturn(Optional.of(job));
        when(jobs.databaseClock()).thenReturn(Instant.now());
    }

    private ResultAdmissionService.AdmissionIdentity identity() {
        return new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 0, LEASE);
    }

    @Test
    void refusesToFinishAfterAWriterWithdrewConsent() {
        var attempt = identity();
        when(receipts.writerRefusesAiHeld(job.getId(), 1, 0)).thenReturn(true);

        assertThatThrownBy(() -> service.finishAnswers(attempt, () -> {}, ignored -> false, completed -> {
                    throw new AssertionError("The host must not receive the review");
                }))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        assertThat(job.getAdmissionDigest()).isNull();
    }

    @Test
    void aLateAnswerForAnEndedVersionIsDiscardedUntilTheSealWithholdsIt() {
        submittedVersionEnded();
        job.setCapture(null);
        var practice = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.load(job)).thenReturn(List.of(practice));
        when(assignments.withholdEndedVersion(job)).thenReturn(List.of(new WithheldItem(31, 2, "VERSION_UNAVAILABLE")));

        submit(practice.practiceSlug());
        assertThat(job.getCapture()).isNull();
        service.finishAnswers(identity(), () -> {}, ignored -> false, completed -> {
            var capture = Objects.requireNonNull(completed.getCapture());
            assertThat(capture.has("answerAttempt")).isFalse();
            assertThat(capture.path("admission").path("resultIds")).isEmpty();
            assertThat(capture.path("withheld").get(0).path("reason").asString())
                    .isEqualTo("VERSION_UNAVAILABLE");
        });
        assertThat(ResultAdmissionService.isAdmitted(job)).isTrue();
    }

    private void submit(String slug) {
        var candidate = new ResultCandidate(
                31,
                32,
                2,
                "docs:one",
                5L,
                ResultOutcome.MET,
                "Names",
                "The names are clear.",
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                List.of());
        answerAdmission.saveAnswer(
                identity(),
                slug,
                mapper.valueToTree(candidate),
                () -> {},
                (owned, pinned, earlier) -> () ->
                        new AnswerAdmission.PracticeEnd(List.of(candidate), null, null, mock(RecordedManifest.class)));
    }

    @Test
    void copyLossClearsOnlyAnOpenAttemptsCapture() {
        var attempt = identity();
        when(writeGuard.holdsEndedVersion(1, job.getReviewId())).thenReturn(true, false);
        var capture = mapper.createObjectNode().put("answerAttempt", 0);
        job.setCapture(capture);
        assertThat(service.restartAfterCopyLoss(attempt)).as("version ended").isFalse();
        assertThat(job.getCapture()).isEqualTo(capture);

        assertThat(service.restartAfterCopyLoss(attempt)).isTrue();
        assertThat(job.getCapture()).isNull();
        assertThat(service.sealIfComplete(attempt)).isTrue();
        var sealed = Objects.requireNonNull(job.getCapture()).deepCopy();
        assertThat(service.restartAfterCopyLoss(attempt)).as("already admitted").isFalse();
        assertThat(job.getCapture()).isEqualTo(sealed);
    }

    @Test
    void refusesASealForAnotherReviewJobOrAttempt() {
        var attempt = identity();
        var foreignReview = SealResultsRequestDTO.ofServer(UUID.randomUUID(), job.getId(), 0);
        var foreignJob = SealResultsRequestDTO.ofServer(job.getReviewId(), UUID.randomUUID(), 0);
        var stale = SealResultsRequestDTO.ofServer(job.getReviewId(), job.getId(), 1);
        for (var request : List.of(foreignReview, foreignJob, stale))
            assertThatThrownBy(() -> service.seal(attempt, request))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        assertThat(job.getAdmissionDigest()).isNull();
    }

    @Test
    void aLostAttemptFolderCanBeRebuiltOnceBeforeSealing() {
        sealable();
        doThrow(new AttemptFolderBusyException("Missing"))
                .doNothing()
                .when(receipts)
                .holdCopyAdmission();
        assertThat(service.sealIfComplete(identity())).isTrue();
        assertThat(ResultAdmissionService.isAdmitted(job)).isTrue();
    }

    @Test
    void aSecondFolderLossLeavesTheAttemptRetryable() {
        var attempt = identity();
        doThrow(new AttemptFolderBusyException("Missing")).when(receipts).holdCopyAdmission();
        assertThatThrownBy(() -> service.sealIfComplete(attempt)).isInstanceOf(AttemptFolderBusyException.class);
        assertThat(job.getAdmissionDigest()).isNull();
    }

    @Test
    void anInterruptedAttemptWithoutACaptureSealsWithoutInventingAResult() {
        var assignment = sealable();
        job.setCapture(null);
        when(assignments.open(job)).thenReturn(List.of(assignment)).thenReturn(List.of());

        service.finishInterrupted(identity(), ReviewStopReason.EXECUTION_FAILED);
        assertThat(ResultAdmissionService.isAdmitted(job)).isTrue();
        var capture = Objects.requireNonNull(job.getCapture());
        assertThat(capture.path("admission").path("resultIds")).isEmpty();
        assertThat(capture.path("nonResults").get(0).path("reason").asString()).isEqualTo("EXECUTION_FAILED");
    }

    @Test
    void interruptionKeepsTheFinishedResultAndRecordsOnlyTheUnfinishedPracticeAsOwed() {
        var finished = sealable();
        var pinned = finished.practice();
        var open = new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(job.getReviewId(), 41, 2),
                finished.item(),
                finished.version(),
                finished.people(),
                "links",
                new PinnedPractice(
                        41, 42, pinned.definition(), pinned.reviewDigest(), pinned.method(), pinned.level()));
        when(assignments.load(job)).thenReturn(List.of(finished, open));
        when(assignments.open(job)).thenReturn(List.of(open)).thenReturn(List.of());
        var judged = ReviewItem.builder()
                .practiceId(31)
                .itemId(2)
                .jobId(job.getId())
                .evidenceCopyId(UUID.randomUUID())
                .detail(mapper.createObjectNode().put("admissionAttempt", 0).put("answerDigest", "answer"))
                .build();
        judged.judge();
        var owed =
                ReviewItem.builder().practiceId(41).itemId(2).jobId(job.getId()).build();
        doAnswer(call -> {
                    owed.withhold("NOT_RUN");
                    return null;
                })
                .when(members)
                .fail(eq(1L), eq(open.id()), eq(job.getId()), any());
        when(items.findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(1, job.getReviewId(), job.getId()))
                .thenReturn(List.of(judged, owed));
        var resultId = UUID.randomUUID();
        when(results.ofJob(1, job.getReviewId(), job.getId(), 0))
                .thenReturn(List.of(Result.builder().id(resultId).build()));
        job.setCapture(mapper.createObjectNode().put("program", "transient"));

        service.finishInterrupted(identity(), ReviewStopReason.TIMED_OUT);
        var capture = Objects.requireNonNull(job.getCapture()).deepCopy();
        assertThat(capture.has("program")).isFalse();
        assertThat(mapper.treeToValue(capture.path("admission"), AdmissionReceipt.class))
                .isEqualTo(new AdmissionReceipt(List.of(resultId), List.of(new WithheldItem(41, 2, "NOT_RUN"))));
        assertThat(capture.path("nonResults")).hasSize(1);
        assertThat(capture.path("nonResults").get(0).path("practiceSlug").asString())
                .isEqualTo("links");
        assertThat(capture.path("nonResults").get(0).path("reason").asString()).isEqualTo("TIMED_OUT");
        assertThat(service.sealIfComplete(identity())).isFalse();
        service.finishInterrupted(identity(), ReviewStopReason.CANCELLED);
        assertThat(job.getCapture()).isEqualTo(capture);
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
        verify(boardSeal, never()).accept(any(), any(), any());
        verify(members, never()).fail(anyLong(), any(), any(), any());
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

        verify(members, never()).fail(anyLong(), any(), any(), any());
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
