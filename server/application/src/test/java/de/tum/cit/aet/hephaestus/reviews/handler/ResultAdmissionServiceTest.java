package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.only;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.agentruns.context.AttemptFolderBusyException;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.context.providers.PublicHistoryContentSource;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.AdmittedResultProjectionService;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionRecords;
import de.tum.cit.aet.hephaestus.mentor.handler.FeedbackCompositionService;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.PinnedInlineAnchorQuery;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionContext;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedReviewQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemIdentityQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedBoardReviewHandoff;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.Boards;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.SharedWorkAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class ResultAdmissionServiceTest extends BaseUnitTest {
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final FeedbackProducerSelection producers = legacyProducer(events);
    private final AgentRuns runs = mock(AgentRuns.class);
    private static final UUID LEASE = UUID.fromString("fafb277e-9c90-58ff-9167-1f1b3b0dce88");

    private final JsonMapper mapper = new JsonMapper();
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewJobOutput output = mock(ReviewJobOutput.class);
    private final AdmittedResultQuery proof = mock(AdmittedResultQuery.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final PublicReviewEligibility publicEligibility = mock(PublicReviewEligibility.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final EvidenceFileReads reads = mock(EvidenceFileReads.class);
    private final ReviewCompositionBasisRepository bases = mock(ReviewCompositionBasisRepository.class);
    private final FeedbackStore feedback = mock(FeedbackStore.class);
    private final ReviewAssignmentStore members = mock(ReviewAssignmentStore.class);
    private final ReviewWriteGuard writeGuard = mock(ReviewWriteGuard.class);
    private final PublicHistoryContentSource history = mock(PublicHistoryContentSource.class);
    private final CompositionRecords records = mock(CompositionRecords.class);
    private final FeedbackCompositionService composition = new FeedbackCompositionService(
            feedback,
            mock(PreparedReviewQuery.class),
            records,
            mock(ResultHistoryQuery.class),
            mock(HistoryCopies.class),
            mock(FeedbackHistoryQuery.class),
            mock(ProductReferenceQuery.class));
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ReviewJob job = RuntimeReviewTestData.job();
    private ResultAdmissionService service;
    private CompositionAdmissions answers;
    private ReviewCompletion completion;
    private final ReviewItemRepository items = mock(ReviewItemRepository.class);
    private final ResultRepository results = mock(ResultRepository.class);

    @BeforeEach
    void setup() {
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient()
                .when(receipts.indexLateRead(any(), any(), any()))
                .thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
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
        lenient()
                .when(feedback.compositionContext(anyLong(), any(), any()))
                .thenReturn(new FeedbackCompositionContext(null, null));
        lenient()
                .when(feedback.privateProgress(anyLong(), any(), anyLong(), any()))
                .thenReturn(PrivateFeedbackProgress.NONE);
        completion = spy(new ReviewCompletion(
                output,
                items,
                results,
                members,
                assignments,
                reads,
                receipts,
                bases,
                mapper,
                new PracticeCatalogInjector(mapper),
                jobs,
                producers));
        service = new ResultAdmissionService(
                jobs, proof, assignments, receipts, mapper, manager, writeGuard, completion, runs);
        answers = new CompositionAdmissions(
                service,
                runs,
                jobs,
                manager,
                proof,
                assignments,
                new AdmittedResultProjectionService(
                        assignments,
                        publicEligibility,
                        mock(PinnedInlineAnchorQuery.class),
                        mock(ProblemIdentityQuery.class),
                        mapper),
                receipts,
                history,
                composition);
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
        verify(jobs, never()).findByIdAndWorkspaceIdForUpdate(any(), anyLong());
        verify(jobs).recordAnswer(eq(job.getId()), eq(1L), eq(LEASE), eq(0), any(), any());
        assertThatThrownBy(() -> service.saveAnswer(
                        attempt, assignment.practiceSlug(), body.put("result", "other"), () -> {}, (owned, pinned) -> {
                            throw new AssertionError();
                        }))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(
                                ((ResponseStatusException) e).getStatusCode().value())
                        .isEqualTo(409));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheAttemptWhenThePersonOfOnePracticeLeftTheReview(boolean progressed) {
        var assignment = sealable();
        if (progressed) job.setCapture(mapper.createObjectNode().put("answerAttempt", 0));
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
        when(output.save(any(), any(), any()))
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
        if (progressed) verify(jobs, never()).recordAnswer(any(), anyLong(), any(), anyInt(), any(), any());
        else verify(jobs).recordAnswer(job.getId(), 1L, LEASE, 0, job.getEvidenceCopyId(), null);
        verify(bases, never()).save(any());
    }

    @Test
    void readsOnlyAnOpenAnswerWithALiveCopyAndConsentingWriters() {
        var attempt = identity();
        when(receipts.vouchesForLiveAttempt(attempt)).thenReturn(true, true, false, true);
        when(receipts.writerRefusesAi(job.getId(), 1, 0)).thenReturn(false, false, true);

        assertThat(service.readAnswer(attempt, owned -> owned::getId)).contains(job.getId());
        assertThatThrownBy(() -> service.readAnswer(attempt, owned -> owned::getId))
                .as("the copy expired")
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        assertThatThrownBy(() -> service.readAnswer(attempt, owned -> owned::getId))
                .as("a writer withdrew consent")
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("sealed");
        assertThatThrownBy(() -> service.readAnswer(attempt, owned -> owned::getId))
                .as("the answer is final")
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
    }

    @Test
    void shouldDiscardEvidenceWhenItsWriterWithdrawsDuringTheRead() {
        var attempt = identity();
        when(receipts.vouchesForLiveAttempt(attempt)).thenReturn(true);
        when(receipts.writerRefusesAi(job.getId(), 1, 0)).thenReturn(false, true);

        assertThatThrownBy(() -> service.readAnswer(attempt, owned -> owned::getId))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        verify(jobs, never()).findByIdAndWorkspaceIdForUpdate(any(), anyLong());
    }

    @Test
    void shouldSkipEvidenceOfAnEndedVersionBeforeAnyRead() {
        when(writeGuard.holdsEndedVersion(1, job.getReviewId())).thenReturn(true);

        assertThat(service.<String>readAnswer(identity(), _ -> {
                    throw new AssertionError("An ended version cannot prepare an evidence read");
                }))
                .isEmpty();
    }

    @Test
    void shouldDiscardEvidenceWhenItsSubmittedVersionEndsDuringTheRead() {
        when(writeGuard.holdsEndedVersion(1, job.getReviewId())).thenReturn(false, true);
        when(receipts.vouchesForLiveAttempt(identity())).thenReturn(true);

        assertThat(service.readAnswer(identity(), _ -> () -> "withdrawn words")).isEmpty();
    }

    @Test
    void refusesToSaveOrFinishAfterAWriterWithdrewConsent() {
        var attempt = identity();
        when(receipts.vouchesForLiveAttempt(attempt)).thenReturn(true);
        when(receipts.writerRefusesAiHeld(job.getId(), 1, 0)).thenReturn(true);

        assertThatThrownBy(() -> submit("clear-names"))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        assertThatThrownBy(() -> service.finishAnswers(attempt, () -> {}, completed -> {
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
        service.finishAnswers(identity(), () -> {}, completed -> {
            var capture = Objects.requireNonNull(completed.getCapture());
            assertThat(capture.has("answerAttempt")).isFalse();
            assertThat(capture.path("admission").path("resultIds")).isEmpty();
            assertThat(capture.path("withheld").get(0).path("reason").asString())
                    .isEqualTo("VERSION_UNAVAILABLE");
        });
        assertThat(ResultAdmissionService.isAdmitted(job)).isTrue();
    }

    @Test
    void refusesAnswersOutsideTheAssignmentOrAfterTheSeal() {
        var assignment = sealable();
        when(receipts.vouchesForLiveAttempt(identity())).thenReturn(true);
        when(assignments.admissible(job)).thenReturn(List.of(assignment));
        assertThatThrownBy(() -> submit("other")).isInstanceOf(JobDeliveryException.class);
        var member = ReviewItem.builder()
                .jobId(job.getId())
                .state(ReviewItemState.JUDGED)
                .build();
        when(items.lockAssignment(1, job.getReviewId(), 31, 2)).thenReturn(Optional.of(member));
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("sealed");
        assertThatThrownBy(() -> submit(assignment.practiceSlug()))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        assertThat(job.getAdmissionDigest()).isEqualTo("sealed");
    }

    @Test
    void refusesAnAnswerWhenAnotherJobTookTheAssignment() {
        var assignment = sealable();
        var member = ReviewItem.builder()
                .jobId(UUID.randomUUID())
                .state(ReviewItemState.JUDGED)
                .build();
        when(receipts.vouchesForLiveAttempt(identity())).thenReturn(true);
        when(assignments.admissible(job)).thenReturn(List.of(assignment));
        when(items.lockAssignment(1, job.getReviewId(), 31, 2)).thenReturn(Optional.of(member));

        assertThatThrownBy(() -> submit(assignment.practiceSlug()))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        assertThat(member.getDetail()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"expired", "missing", "erased", "no inputs"})
    void refusesToRecordAnAnswerThatLostItsEvidence(String loss) {
        var assignment = sealable();
        var copy = UUID.randomUUID();
        var member = ReviewItem.builder().jobId(job.getId()).build();
        when(assignments.admissible(job)).thenReturn(List.of(assignment));
        when(items.lockAssignment(1, job.getReviewId(), 31, 2)).thenReturn(Optional.of(member));
        when(receipts.vouchesForLiveAttempt(identity())).thenReturn(!loss.equals("expired"));
        when(receipts.completeReceipt(identity()))
                .thenReturn(loss.equals("missing") ? Optional.empty() : Optional.of(copy));
        when(receipts.holdVouchingReceipt(identity(), copy)).thenReturn(!loss.equals("erased"));
        if (loss.equals("no inputs")) {
            when(output.save(eq(job), any(), any()))
                    .thenReturn(new AdmissionReceipt(List.of(UUID.randomUUID()), List.of()));
        } else {
            when(output.save(eq(job), any(), any()))
                    .thenThrow(new AssertionError("A lost receipt cannot authorize results"));
        }

        assertThatThrownBy(() -> submit(assignment.practiceSlug()))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        assertThat(member.getDetail()).isNull();
        assertThat(Objects.requireNonNull(job.getCapture()).has("answerAttempt"))
                .isFalse();
    }

    @Test
    void aTrialKeepsItsAnswerWithoutRetainingWorkForComposition() {
        var practice = RuntimeReviewTestData.assignment(5L, null);
        var copy = UUID.randomUUID();
        var member =
                ReviewItem.builder().jobId(job.getId()).evidenceCopyId(copy).build();
        when(items.findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(1, job.getReviewId(), job.getId()))
                .thenReturn(List.of(member));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.TRIAL, practice));
        when(assignments.admissible(job)).thenReturn(List.of(practice));
        when(receipts.vouchesForLiveAttempt(identity())).thenReturn(true);
        when(receipts.completeReceipt(identity())).thenReturn(Optional.of(copy));
        when(receipts.holdVouchingReceipt(identity(), copy)).thenReturn(true);
        when(items.lockAssignment(1, job.getReviewId(), 31, 2)).thenReturn(Optional.of(member));
        when(output.save(eq(job), any(), any())).thenAnswer(call -> {
            member.tried();
            member.setDetail(mapper.createObjectNode().put("admissionAttempt", 0));
            return new AdmissionReceipt(List.of(), List.of());
        });
        submit(practice.practiceSlug());
        assertThat(Objects.requireNonNull(member.getDetail()).has("answerDigest"))
                .isTrue();
        assertThat(service.sealUnmeasured(identity(), sealRequest())).isFalse();
        assertThat(job.getFeedbackProducer()).isNull();
        assertThat(Objects.requireNonNull(job.getCapture()).path("admission").path("resultIds"))
                .isEmpty();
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
        service.saveAnswer(
                identity(),
                slug,
                mapper.valueToTree(candidate),
                () -> {},
                (owned, pinned) -> new ResultAdmissionService.PracticeEnd(List.of(candidate), null, null));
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
        assertThat(service.sealUnmeasured(attempt, admissionWithRetainedInputs(null)))
                .isFalse();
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
        assertThat(service.admittedResults(job)).isFalse();
        var capture = Objects.requireNonNull(job.getCapture());
        assertThat(capture.path("admission").path("resultIds")).isEmpty();
        assertThat(capture.path("nonResults").get(0).path("reason").asString()).isEqualTo("EXECUTION_FAILED");
    }

    @Test
    void onlyResultsOfTheAdmittedAttemptCanResumeComposition() {
        var result = notMet(List.of());
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(List.of(result));
        assertThat(service.admittedResults(job)).isFalse();
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        RuntimeJobTestData.attempt(job, 1);
        assertThat(service.admittedResults(job)).isTrue();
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
                    ReviewStopReason reason = call.getArgument(3);
                    owed.withhold(reason.name());
                    return null;
                })
                .when(members)
                .fail(eq(1L), eq(open.id()), eq(job.getId()), any(), any());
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
        assertThat(service.sealUnmeasured(identity(), sealRequest())).isTrue();
        service.finishInterrupted(identity(), ReviewStopReason.CANCELLED);
        assertThat(job.getCapture()).isEqualTo(capture);
    }

    @Test
    void anApplicabilityDecisionAloneCannotStartCompositionEvenWhenReplayed() {
        sealable();
        var skipped = ReviewItem.builder()
                .state(ReviewItemState.JUDGED)
                .evidenceCopyId(UUID.randomUUID())
                .detail(mapper.createObjectNode().put("admissionAttempt", 0))
                .build();
        when(items.findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(1, job.getReviewId(), job.getId()))
                .thenReturn(List.of(skipped));
        assertThat(service.sealUnmeasured(identity(), sealRequest())).isFalse();
        assertThat(service.sealUnmeasured(identity(), sealRequest())).isFalse();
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
    void shouldPrepareOneAtomicPackageAndReturnItsCanonicalReceipt() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        UUID resultId = UUID.randomUUID();
        var candidate = mock(ResultCandidate.class);
        when(candidate.developerId()).thenReturn(5L);
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0))
                .thenReturn(List.of(new AdmittedResultSnapshot(resultId, candidate, List.of())));
        UUID feedbackId = FeedbackIds.onWork(1, job.getReviewId(), 5);
        Instant preparedAt = Instant.parse("2026-10-14T06:00:00Z");
        when(feedback.prepareAll(eq(1L), eq(job.getReviewId()), any(), isNull()))
                .thenReturn(new PreparedPackage(
                        "package-digest",
                        preparedAt,
                        List.of(new PreparedFeedback(feedbackId, "piece-digest", preparedAt))));
        var request = new FeedbackPackage(
                List.of(resultId),
                List.of(new ComposedFeedback(
                        FeedbackDestination.ON_WORK,
                        List.of(resultId),
                        "Use clear names.",
                        List.of(),
                        null,
                        new FeedbackCompositionTrace(
                                List.of(new FeedbackCompositionTrace.CopySupport(
                                        FeedbackCopyKind.SUMMARY,
                                        0,
                                        List.of(new FeedbackCompositionTrace.Support(resultId, null)))),
                                List.of(),
                                null,
                                null),
                        null)),
                true,
                null,
                null);
        var response = answers.publishPackage(identity(), request);
        assertThat(response.pieces().stream().map(PreparedFeedback::feedbackId).toList())
                .containsExactly(feedbackId);
        assertThat(response.packageDigest()).isEqualTo("package-digest");
        assertThat(response.preparedAt()).isEqualTo(preparedAt);
        verify(feedback).prepareAll(eq(1L), eq(job.getReviewId()), any(), isNull());
        verify(feedback, never()).compositionContext(anyLong(), any(), any());
        verify(records).publicReviewAccepted(1, job.getReviewId(), job.getId(), 0, preparedAt, "package-digest");
    }

    @Test
    void shouldRejectAnOldWorkerAttemptBeforePreparingAnything() {
        var stale = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 1, LEASE);
        assertThatThrownBy(() ->
                        answers.publishPackage(stale, new FeedbackPackage(List.of(), List.of(), false, null, null)))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        verifyNoInteractions(feedback, proof);
    }

    @Test
    void shouldKeepTheSealButReadNoHistoryWhenTheRecheckAfterTheSealRefuses() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        var request = new SealResultsRequestDTO(3, job.getReviewId(), job.getId(), 0);
        var writes = new AtomicInteger();
        when(completion.receipt(job)).thenAnswer(call -> {
            writes.incrementAndGet();
            return new AdmissionReceipt(List.of(), List.of());
        });
        var refused = new AuthorityRefusedException(new AuthorityRefusal(
                AuthorityBoundary.CONTEXT_READ, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));

        assertThatThrownBy(() -> answers.admit(identity(), request, () -> {
                    throw refused;
                }))
                .isSameAs(refused);

        assertThat(writes.get()).as("the seal committed before the recheck").isEqualTo(1);
        verify(proof, never()).forAttempt(anyLong(), any(), any(), anyInt());
    }

    @Test
    void shouldReadNoPrivateFeedbackWhenTheRecheckUnderThePrivateReadsLocksRefuses() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        var admitted = List.of(new AdmittedResultSnapshot(
                UUID.randomUUID(),
                new ResultCandidate(
                        31,
                        32,
                        20,
                        "docs:one",
                        5L,
                        ResultOutcome.NOT_MET,
                        "Names hide intent",
                        "The names do not say what they hold.",
                        new ResultEvidence(List.of(), null, null, List.of()),
                        null,
                        WorkflowFacts.empty(),
                        List.of()),
                List.of()));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(admitted);
        when(publicEligibility.publicResultIds(job, admitted)).thenReturn(Set.of());
        when(completion.receipt(job)).thenReturn(new AdmissionReceipt(List.of(), List.of()));
        var request = new SealResultsRequestDTO(3, job.getReviewId(), job.getId(), 0);
        var refused = new AuthorityRefusedException(new AuthorityRefusal(
                AuthorityBoundary.CONTEXT_READ, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));
        var rechecks = new AtomicInteger();

        // The first recheck, after the seal, passes; authority narrows while the private read waits for its locks.
        assertThatThrownBy(() -> answers.admit(identity(), request, () -> {
                    if (rechecks.incrementAndGet() > 1) throw refused;
                }))
                .isSameAs(refused);

        assertThat(rechecks.get())
                .as("the recheck also refuses the answer without private feedback")
                .isEqualTo(3);
        verify(feedback, never()).compositionContext(anyLong(), any(), any());
    }

    @Test
    void shouldAnswerWithThePublicResultsWhenThePrivateReadFails() {
        var admitted = admittedReview();
        when(feedback.compositionContext(anyLong(), any(), any()))
                .thenThrow(new IllegalStateException("The earlier feedback cannot be read"));

        var answer = answers.admittedResponse(job);

        assertThat(answer.admitted()).singleElement().satisfies(result -> {
            assertThat(result.resultId()).isEqualTo(admitted.getFirst().id());
            assertThat(result.publicEligible()).isTrue();
        });
        assertThat(answer.practicePageSupport()).isNull();
        assertThat(answer.conversationEligibility()).isNull();
        assertThat(answer.privateHistory()).isNull();
    }

    @Test
    void shouldRefuseAnAttemptThatLostItsLeaseWhileThePrivateReadFailed() {
        admittedReview();
        when(feedback.compositionContext(anyLong(), any(), any())).thenAnswer(call -> {
            job.setRunId(UUID.randomUUID());
            throw new IllegalStateException("The earlier feedback cannot be read");
        });

        assertThatThrownBy(() -> answers.admittedResponse(job))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
    }

    @Test
    void shouldTellWhyThePrivateReadOfACompositionFailed() {
        admittedReview();
        var failure = new IllegalStateException("The earlier feedback cannot be read");
        when(feedback.compositionContext(anyLong(), any(), any())).thenThrow(failure);

        assertThat(answers.beforeAnswers(job).privateFailure()).isSameAs(failure);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseALinkOnTheWorkThatOnlyAPrivateResultQuotes(boolean publish) {
        var admitted = admittedReview("See https://internal.example/run/7");
        var request = onWork(admitted.getFirst().id(), "See https://internal.example/run/7 for the cause.");

        assertThatThrownBy(() -> {
                    if (publish) answers.publishPackage(identity(), request);
                    else answers.checkPackage(identity(), request);
                })
                .isInstanceOfSatisfying(
                        FeedbackTextRefusedException.class,
                        refused -> assertThat(refused.rule()).isEqualTo("LINK"));
    }

    private static FeedbackPackage onWork(UUID resultId, String body) {
        return new FeedbackPackage(
                List.of(resultId),
                List.of(new ComposedFeedback(
                        FeedbackDestination.ON_WORK,
                        List.of(resultId),
                        body,
                        List.of(),
                        null,
                        new FeedbackCompositionTrace(
                                List.of(new FeedbackCompositionTrace.CopySupport(
                                        FeedbackCopyKind.SUMMARY,
                                        0,
                                        List.of(new FeedbackCompositionTrace.Support(resultId, null)))),
                                List.of(),
                                null,
                                null),
                        null)),
                true,
                null,
                null);
    }

    private List<AdmittedResultSnapshot> admittedReview() {
        return admittedReview(null);
    }

    /**
     * An admitted item review of the job with one result that may speak on the work, then, when {@code privateQuote} is
     * given, one that may not and whose evidence quotes it.
     */
    private List<AdmittedResultSnapshot> admittedReview(@Nullable String privateQuote) {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        var admitted = new ArrayList<AdmittedResultSnapshot>();
        admitted.add(notMet(List.of()));
        if (privateQuote != null)
            admitted.add(notMet(List.of(new EvidenceCitation(
                    new SourceKind("docs.document"),
                    "document.md",
                    "document.md",
                    null,
                    null,
                    1,
                    1,
                    privateQuote,
                    null,
                    null))));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(admitted);
        when(publicEligibility.publicResultIds(job, admitted))
                .thenReturn(Set.of(admitted.getFirst().id()));
        return admitted;
    }

    private static AdmittedResultSnapshot notMet(List<EvidenceCitation> citations) {
        return new AdmittedResultSnapshot(
                UUID.randomUUID(),
                new ResultCandidate(
                        31,
                        32,
                        20,
                        "docs:one",
                        5L,
                        ResultOutcome.NOT_MET,
                        "Names hide intent",
                        "The names do not say what they hold.",
                        new ResultEvidence(citations, null, null, List.of()),
                        null,
                        WorkflowFacts.empty(),
                        List.of()),
                List.of());
    }

    @Test
    void shouldKeepAdmissionIdempotentAndRejectChangedPayload() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(List.of());
        when(publicEligibility.publicResultIds(job, List.of())).thenReturn(Set.of());
        var request = new SealResultsRequestDTO(3, job.getReviewId(), job.getId(), 0);
        var writes = new AtomicInteger();
        when(completion.receipt(job)).thenAnswer(call -> {
            writes.incrementAndGet();
            return new AdmissionReceipt(List.of(), List.of());
        });
        answers.admit(identity(), request, () -> {});
        answers.admit(identity(), request, () -> {});
        assertThat(writes.get()).isEqualTo(1);
        job.setAdmissionDigest("another-payload");
        assertThatThrownBy(() -> answers.admit(identity(), request, () -> {}))
                .isInstanceOf(AdmissionConflictException.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void keepsThePinnedPracticeUntilTheSealOnlyWhileItsCopyStillVouches(boolean valid) {
        var deadline = Instant.now().plusSeconds(3600);
        var request = admissionWithRetainedInputs(deadline);
        var practice = RuntimeReviewTestData.assignment(5L, null);
        var copy = UUID.randomUUID();
        var member =
                ReviewItem.builder().jobId(job.getId()).evidenceCopyId(copy).build();
        when(items.findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(1, job.getReviewId(), job.getId()))
                .thenReturn(List.of(member));
        when(assignments.admissible(job)).thenReturn(List.of(practice));
        when(receipts.vouchesForLiveAttempt(identity())).thenReturn(true);
        when(receipts.completeReceipt(identity())).thenReturn(Optional.of(copy));
        when(receipts.holdVouchingReceipt(identity(), copy)).thenReturn(true);
        when(items.lockAssignment(1, job.getReviewId(), 31, 2)).thenReturn(Optional.of(member));
        when(output.save(eq(job), any(), any())).thenAnswer(call -> {
            member.judge();
            member.setDetail(mapper.createObjectNode().put("admissionAttempt", 0));
            return new AdmissionReceipt(List.of(UUID.randomUUID()), List.of());
        });
        var snapshot = EvidenceSnapshotFixtures.snapshot(mapper, "docs.document");
        EvidenceSnapshotFixtures.availableSource(snapshot, "docs.document.core", null)
                .withObject("state")
                .put("content", "EMPTY");
        var history = SandboxLayout.HISTORY_PREFIX + "previous.json";
        when(reads.originalCompositionInputs(job, List.of()))
                .thenReturn(Optional.of(Map.of(
                        SandboxLayout.MANIFEST_PATH,
                        mapper.writeValueAsBytes(snapshot.path("manifest")),
                        history,
                        "private".getBytes(StandardCharsets.UTF_8))));
        var stored = new HashMap<UUID, ReviewCompositionBasis>();
        when(bases.findByWorkspaceIdAndJobId(1, job.getId()))
                .thenAnswer(call -> Optional.ofNullable(stored.get(job.getId())));
        when(bases.save(any())).thenAnswer(call -> {
            ReviewCompositionBasis basis = call.getArgument(0);
            stored.put(basis.getJobId(), basis);
            return basis;
        });
        when(bases.deleteForJob(1, job.getId())).thenAnswer(call -> stored.remove(job.getId()) == null ? 0 : 1);
        when(receipts.vouchesForOriginalCopy(copy, job.getId(), 1, 0)).thenReturn(valid);
        doReturn(new FeedbackProducerSelection.Choice(
                        FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_FEEDBACK_ROUTE))
                .when(producers)
                .choose(eq(job), any(), any(), any());

        submit(practice.practiceSlug());
        var basis = Objects.requireNonNull(stored.get(job.getId()));
        assertThat(basis.getExpiresAt()).isEqualTo(deadline);
        assertThat(basis.getAdmissionDigest()).isNull();
        assertThat(basis.getPayload().path("files").has(SandboxLayout.PRACTICES_PREFIX + "clear-names.md"))
                .isTrue();
        assertThat(basis.getPayload().path("files").has(history)).isTrue();
        var detail = Objects.requireNonNull(member.getDetail());
        assertThat(detail.has("answerDigest")).isTrue();
        assertThat(detail.path("admissionAttempt").asInt(-1)).isZero();

        service.seal(identity(), request);
        if (!valid) {
            assertThat(stored).isEmpty();
            return;
        }
        var sealed = Objects.requireNonNull(stored.get(job.getId()));
        assertThat(sealed.getAdmissionDigest()).isEqualTo(job.getAdmissionDigest());
        assertThat(sealed.getPayload().path("files").has(history)).isFalse();
        var retained = new HashMap<String, byte[]>();
        sealed.getPayload()
                .path("files")
                .properties()
                .forEach(entry -> retained.put(
                        entry.getKey(),
                        Base64.getDecoder().decode(entry.getValue().asString())));
        assertThat(sealed.getBasisDigest()).isEqualTo(ReviewCompositionBasis.digest(retained));
    }

    @Test
    void shouldBoundRetainedWriterInputsByTheirOriginalOccasionDeadline() {
        var deadline = Instant.now().plusSeconds(3600);
        var request = admissionWithRetainedInputs(deadline);
        var copyId = UUID.randomUUID();
        when(receipts.completeReceipt(identity())).thenReturn(Optional.of(copyId));
        when(receipts.holdVouchingReceipt(identity(), copyId)).thenReturn(true);
        when(reads.originalCompositionInputs(job))
                .thenReturn(
                        Optional.of(Map.of("context/original.txt", "Original work".getBytes(StandardCharsets.UTF_8))));

        answers.admit(identity(), request, () -> {});

        var saved = ArgumentCaptor.forClass(ReviewCompositionBasis.class);
        verify(bases).save(saved.capture());
        assertThat(saved.getValue().getExpiresAt()).isEqualTo(deadline);
        assertThat(saved.getValue().getCopyId()).isEqualTo(copyId);
        assertThat(saved.getValue().getPayload().path("files").has("context/original.txt"))
                .isTrue();
    }

    @Test
    void shouldKeepNoNewWriterInputCopyAfterTheOccasionDeadline() {
        var request = admissionWithRetainedInputs(Instant.now().minusSeconds(1));

        answers.admit(identity(), request, () -> {});

        verify(bases, never()).save(any());
    }

    @Test
    void shouldKeepTheExistingWriterRetentionForWorkWithoutARetainedOccasion() {
        var request = admissionWithRetainedInputs(null);
        var copyId = UUID.randomUUID();
        when(receipts.completeReceipt(identity())).thenReturn(Optional.of(copyId));
        when(receipts.holdVouchingReceipt(identity(), copyId)).thenReturn(true);
        when(reads.originalCompositionInputs(job))
                .thenReturn(
                        Optional.of(Map.of("context/current.txt", "Current work".getBytes(StandardCharsets.UTF_8))));
        var before = Instant.now();

        answers.admit(identity(), request, () -> {});

        var after = Instant.now();
        var saved = ArgumentCaptor.forClass(ReviewCompositionBasis.class);
        verify(bases).save(saved.capture());
        assertThat(saved.getValue().getExpiresAt())
                .isBetween(before.plus(ReviewCompositionBasis.RETENTION), after.plus(ReviewCompositionBasis.RETENTION));
    }

    private SealResultsRequestDTO admissionWithRetainedInputs(@Nullable Instant deadline) {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        var original = RuntimeReviewTestData.review(ReviewKind.ITEM, assignment);
        var review = deadline == null
                ? original
                : new ReviewSnapshot(
                        original.id(),
                        original.workspaceId(),
                        original.item(),
                        original.kind(),
                        original.version(),
                        ReviewOrigin.EVENT,
                        original.rolloutRevision(),
                        original.practices(),
                        UUID.randomUUID(),
                        deadline);
        when(assignments.review(job)).thenReturn(review);
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(List.of());
        when(publicEligibility.publicResultIds(job, List.of())).thenReturn(Set.of());
        var request = new SealResultsRequestDTO(3, job.getReviewId(), job.getId(), 0);
        when(completion.receipt(job)).thenReturn(new AdmissionReceipt(List.of(), List.of()));
        return request;
    }

    @Test
    void completedEmptyPublicCompositionRecordsAcceptanceWithoutInventingFeedback() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        when(assignments.review(job))
                .thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, RuntimeReviewTestData.assignment(5L, null)));
        var acceptedAt = Instant.parse("2026-10-14T10:00:00Z");
        when(feedback.prepareAll(1, job.getReviewId(), List.of(), null))
                .thenReturn(new PreparedPackage("empty-package", acceptedAt, List.of()));
        var response = answers.publishPackage(identity(), new FeedbackPackage(List.of(), List.of(), true, null, null));
        assertThat(response.pieces().stream().map(PreparedFeedback::feedbackId).toList())
                .isEmpty();
        verify(records).publicReviewAccepted(1, job.getReviewId(), job.getId(), 0, acceptedAt, "empty-package");
    }

    @Test
    void privateOnlyPreparationDoesNotRecordPublicAcceptance() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        when(assignments.review(job))
                .thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, RuntimeReviewTestData.assignment(5L, null)));
        var acceptedAt = Instant.parse("2026-10-14T10:00:00Z");
        when(feedback.prepareAll(1, job.getReviewId(), List.of(), null))
                .thenReturn(new PreparedPackage("empty-package", acceptedAt, List.of()));
        answers.publishPackage(identity(), new FeedbackPackage(List.of(), List.of(), false, null, null));
        verifyNoInteractions(records);
    }

    @Test
    void shouldReadPrivateProgressPerDestinationForTheAdmittedResults() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        when(assignments.review(job))
                .thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, RuntimeReviewTestData.assignment(5L, null)));
        UUID carded = UUID.randomUUID(), pending = UUID.randomUUID();
        var admitted =
                List.of(admitted(carded, 11, ResultOutcome.NOT_MET), admitted(pending, 12, ResultOutcome.NOT_MET));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(admitted);
        var progress = new PrivateFeedbackProgress(
                Set.of(carded), 1, 0, Map.of(FeedbackDestination.PRACTICE_PAGE, Set.of(carded)));
        when(feedback.privateProgress(1, job.getReviewId(), 5, List.of(carded, pending)))
                .thenReturn(progress);

        assertThat(answers.privateProgress(job).decidedByDestination())
                .as("a page card decides its practice on the page only")
                .containsExactly(Map.entry(FeedbackDestination.PRACTICE_PAGE, Set.of(carded)));
    }

    private void submittedVersionEnded() {
        when(writeGuard.holdsEndedVersion(1, job.getReviewId())).thenReturn(true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"sealUnmeasured", "sealIfComplete", "finishInterrupted"})
    void shouldAnnounceOnlyTheObservationsProducerWhenTheSubmittedVersionEnded(String seal) {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.load(job)).thenReturn(List.of(assignment));
        submittedVersionEnded();
        when(assignments.withholdEndedVersion(job))
                .thenReturn(List.of(new WithheldItem(
                        assignment.id().practiceId(), assignment.id().itemId(), "VERSION_UNAVAILABLE")));

        switch (seal) {
            case "sealUnmeasured" ->
                assertThat(service.sealUnmeasured(identity(), sealRequest())).isFalse();
            case "sealIfComplete" ->
                assertThat(service.sealIfComplete(identity())).isTrue();
            default -> service.finishInterrupted(identity(), ReviewStopReason.TIMED_OUT);
        }

        assertThat(ResultAdmissionService.isAdmitted(job)).isTrue();
        assertThat(job.getFeedbackProducer()).isEqualTo(FeedbackProducer.OBSERVATIONS);
        var capture = Objects.requireNonNull(job.getCapture());
        assertThat(capture.path("withheld").get(0).path("reason").asString()).isEqualTo("VERSION_UNAVAILABLE");
        var order = inOrder(writeGuard);
        order.verify(writeGuard).holdsEndedVersion(1, job.getReviewId());
        order.verify(writeGuard).lock(1, job.getReviewId());
        verifyNoInteractions(output);
        verify(events, only())
                .publishEvent(new ReviewProducerChosen(
                        job.getId(),
                        job.getReviewId(),
                        job.getWorkspaceId(),
                        FeedbackProducer.OBSERVATIONS,
                        FeedbackProducerReason.NO_CURRENT_BOARD));
        verify(members, never()).fail(anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldAnswerARepeatedSealAsBeforeWhenTheSubmittedVersionEndedSince() {
        sealable();
        when(completion.receipt(job)).thenReturn(new AdmissionReceipt(List.of(), List.of()));
        service.sealUnmeasured(identity(), sealRequest());
        var admitted = Objects.requireNonNull(job.getCapture()).deepCopy();
        submittedVersionEnded();

        assertThat(service.sealUnmeasured(identity(), sealRequest())).isFalse();

        assertThat(job.getCapture()).isEqualTo(admitted);
        verify(assignments, never()).withholdEndedVersion(any());
    }

    private ReviewAssignmentSnapshot sealable() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(List.of());
        when(publicEligibility.publicResultIds(job, List.of())).thenReturn(Set.of());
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

        assertThatThrownBy(() -> answers.admit(identity(), sealRequest(), () -> {}))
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

        assertThatThrownBy(() -> answers.admit(continuing, request, () -> {}))
                .isInstanceOf(AdmissionConflictException.class);
    }

    /** A trial never gets a producer. A scan composes nothing, so its job takes only its observations, with no pin. */
    @ParameterizedTest
    @CsvSource({"TRIAL, TRIAL, ,", "SCAN, REQUEST, OBSERVATIONS, SCAN"})
    void shouldPublishNoItemSealForATrialOrScan(
            ReviewKind kind,
            ReviewOrigin origin,
            @Nullable FeedbackProducer producer,
            @Nullable FeedbackProducerReason reason) {
        var assignment = sealable();
        when(assignments.review(job))
                .thenReturn(new ReviewSnapshot(
                        job.getReviewId(),
                        job.getWorkspaceId(),
                        assignment.item(),
                        kind,
                        assignment.version(),
                        origin,
                        1,
                        List.of(assignment.practice())));
        when(completion.receipt(job)).thenReturn(new AdmissionReceipt(List.of(), List.of()));

        assertThat(service.sealUnmeasured(identity(), sealRequest())).isFalse();

        assertThat(job.getFeedbackProducer()).isEqualTo(producer);
        assertThat(job.getFeedbackProducerReason()).isEqualTo(reason);
        verify(producers, never()).choose(any(), any(), any(), any());
        verifyNoInteractions(events);
    }

    @Test
    void shouldCarryTheReasonInTheResponseWhenTheSealWithholdsAnItem() {
        sealable();
        when(completion.receipt(job))
                .thenReturn(new AdmissionReceipt(List.of(), List.of(new WithheldItem(31, 2, "quote_unverified"))));

        var response = answers.admit(identity(), sealRequest(), () -> {});

        assertThat(response.withheld())
                .containsExactly(new AdmissionResponseDTO.Withheld("clear-names", "2", "quote_unverified"));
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
    void shouldCarryEachReasonInTheResponseWhenTheAdmittedCaptureWithholdsItems() {
        sealable();
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        var capture = mapper.createObjectNode();
        capture.putArray("withheld")
                .addObject()
                .put("practiceSlug", "clear-names")
                .put("itemId", "2")
                .put("reason", "source_unavailable");
        job.setCapture(capture);

        var response = answers.admittedResponse(job);

        assertThat(response.withheld())
                .containsExactly(new AdmissionResponseDTO.Withheld("clear-names", "2", "source_unavailable"));
        assertThat(response.admissionDigest()).isEqualTo("admitted");
    }

    @Test
    void shouldRefuseAnAdmissionResponseWhenTheJobIsNotAdmitted() {
        assertThatThrownBy(() -> answers.admittedResponse(job)).isInstanceOf(AdmissionConflictException.class);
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

    private static AdmittedResultSnapshot admitted(UUID id, long practiceId, ResultOutcome outcome) {
        var candidate = mock(ResultCandidate.class);
        when(candidate.developerId()).thenReturn(5L);
        lenient().when(candidate.practiceId()).thenReturn(practiceId);
        lenient().when(candidate.outcome()).thenReturn(outcome);
        return new AdmittedResultSnapshot(id, candidate, List.of());
    }

    /**
     * The real hand-off, with every seal on LEGACY as a route without a cutover takes it. The choice is fixed, so these
     * tests do not depend on the route table that {@link FeedbackProducerSelectionTest} owns.
     */
    static FeedbackProducerSelection legacyProducer(ApplicationEventPublisher events) {
        var selection = spy(new FeedbackProducerSelection(
                mock(ReviewProducerPin.class),
                events,
                mock(ReviewSnapshotQuery.class),
                mock(WorkspaceLocks.class),
                mock(Boards.class),
                mock(SealedBoardReviewHandoff.class),
                mock(BoardFeedbackPort.class),
                mock(SharedWorkAiPermission.class)));
        lenient()
                .doReturn(new FeedbackProducerSelection.Choice(
                        FeedbackProducer.LEGACY, FeedbackProducerReason.UNSUPPORTED_ROUTE))
                .when(selection)
                .choose(any(), any(), any(), any());
        return selection;
    }
}
