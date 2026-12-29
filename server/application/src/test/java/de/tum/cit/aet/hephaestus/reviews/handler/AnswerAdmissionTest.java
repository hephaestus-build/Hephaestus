package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class AnswerAdmissionTest extends BaseUnitTest {
    private static final UUID LEASE = UUID.fromString("fafb277e-9c90-58ff-9167-1f1b3b0dce88");

    private final JsonMapper mapper = new JsonMapper();
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewJobOutput output = mock(ReviewJobOutput.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final ReviewCompositionBasisRepository bases = mock(ReviewCompositionBasisRepository.class);
    private final ReviewItemRepository items = mock(ReviewItemRepository.class);
    private final ReviewWriteGuard writeGuard = mock(ReviewWriteGuard.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final ReviewCompletion completion = new ReviewCompletion(
            output,
            items,
            mock(ResultRepository.class),
            mock(ReviewAssignmentStore.class),
            assignments,
            mock(EvidenceFileReads.class),
            receipts,
            bases,
            mapper,
            new PracticeCatalogInjector(mapper),
            jobs,
            mock(FeedbackProducerSelection.class),
            mock(ItemDescriptorRegistry.class),
            mock(OwnerScope.class));
    private final AnswerAdmission answerAdmission = new AnswerAdmission(
            jobs, assignments, receipts, mapper, manager, writeGuard, completion, mock(ResultAdmissionService.class));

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
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setRunId(LEASE);
        job.setCapture(mapper.createObjectNode());
        when(jobs.findAnswerSnapshot(job.getId(), 1L)).thenReturn(Optional.of(job));
        lenient().when(jobs.findCall(job.getId(), 1L)).thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
    }

    private ReviewAssignmentSnapshot itemAssignment() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        return assignment;
    }

    @Test
    void shouldCheckAndSaveOnceWhenTheHostRepeatsTheSameAnswer() {
        var assignment = itemAssignment();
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
        UUID step = UUID.randomUUID();
        when(items.linkFailure(
                        1L,
                        job.getReviewId(),
                        assignment.id().practiceId(),
                        assignment.id().itemId(),
                        job.getId(),
                        job.getRunId(),
                        1,
                        0,
                        job.getEvidenceCopyId(),
                        assignment.practiceSlug(),
                        step))
                .thenReturn(Optional.of("WORKFLOW_FAILED"));
        var checked = new AtomicInteger();
        var attempt = identity();
        answerAdmission.saveAnswer(attempt, assignment.practiceSlug(), body, () -> {}, (owned, pinned) -> {
            checked.incrementAndGet();
            return new AnswerAdmission.PracticeEnd(List.of(), step, null);
        });
        member.withhold("WORKFLOW_FAILED");
        answerAdmission.saveAnswer(attempt, assignment.practiceSlug(), body, () -> {}, (owned, pinned) -> {
            throw new AssertionError("A repeat must not check or save a second answer");
        });
        assertThat(checked.get()).isOne();
        verify(jobs, never()).findByIdAndWorkspaceIdForUpdate(any(), anyLong());
        verify(jobs).recordAnswer(eq(job.getId()), eq(1L), eq(LEASE), eq(0), any(), any());
        assertThatThrownBy(() -> answerAdmission.saveAnswer(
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
        var assignment = itemAssignment();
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

        answerAdmission.saveAnswer(
                identity(),
                assignment.practiceSlug(),
                mapper.createObjectNode(),
                () -> {},
                (owned, pinned) -> new AnswerAdmission.PracticeEnd(List.of(), null, null));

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

        assertThat(answerAdmission.readAnswer(attempt, owned -> owned::getId)).contains(job.getId());
        assertThatThrownBy(() -> answerAdmission.readAnswer(attempt, owned -> owned::getId))
                .as("the copy expired")
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        assertThatThrownBy(() -> answerAdmission.readAnswer(attempt, owned -> owned::getId))
                .as("a writer withdrew consent")
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("sealed");
        assertThatThrownBy(() -> answerAdmission.readAnswer(attempt, owned -> owned::getId))
                .as("the answer is final")
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
    }

    @Test
    void shouldDiscardEvidenceWhenItsWriterWithdrawsDuringTheRead() {
        var attempt = identity();
        when(receipts.vouchesForLiveAttempt(attempt)).thenReturn(true);
        when(receipts.writerRefusesAi(job.getId(), 1, 0)).thenReturn(false, true);

        assertThatThrownBy(() -> answerAdmission.readAnswer(attempt, owned -> owned::getId))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        verify(jobs, never()).findByIdAndWorkspaceIdForUpdate(any(), anyLong());
    }

    @Test
    void shouldSkipEvidenceOfAnEndedVersionBeforeAnyRead() {
        when(writeGuard.holdsEndedVersion(1, job.getReviewId())).thenReturn(true);

        assertThat(answerAdmission.<String>readAnswer(identity(), _ -> {
                    throw new AssertionError("An ended version cannot prepare an evidence read");
                }))
                .isEmpty();
    }

    @Test
    void shouldDiscardEvidenceWhenItsSubmittedVersionEndsDuringTheRead() {
        when(writeGuard.holdsEndedVersion(1, job.getReviewId())).thenReturn(false, true);
        when(receipts.vouchesForLiveAttempt(identity())).thenReturn(true);

        assertThat(answerAdmission.readAnswer(identity(), _ -> () -> "withdrawn words"))
                .isEmpty();
    }

    @Test
    void refusesAnswersOutsideTheAssignmentOrAfterTheSeal() {
        var assignment = itemAssignment();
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
        var assignment = itemAssignment();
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

    @Test
    void refusesASaveFromAnOldAttempt() {
        var old = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 1, LEASE);
        assertThatThrownBy(() -> answerAdmission.saveAnswer(
                        old, "clear-names", mapper.createObjectNode(), () -> {}, (owned, pinned) -> {
                            throw new AssertionError();
                        }))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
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
                (owned, pinned) -> new AnswerAdmission.PracticeEnd(List.of(candidate), null, null));
    }

    private ResultAdmissionService.AdmissionIdentity identity() {
        return new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 0, LEASE);
    }
}
