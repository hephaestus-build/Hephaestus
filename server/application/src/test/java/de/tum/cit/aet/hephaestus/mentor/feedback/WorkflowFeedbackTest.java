package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackWriting;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackWriting;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

class WorkflowFeedbackTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private static final JsonMapper JSON = new JsonMapper();

    private final UUID reviewId = UUID.randomUUID();
    private final AdmissionIdentity attempt = new AdmissionIdentity(UUID.randomUUID(), 1, 0, UUID.randomUUID());
    private final Review review =
            Review.builder().id(reviewId).itemKind("scm.pull_request").build();
    private final ReviewJob job = new ReviewJob();
    private final ResultAdmissionService admission = mock(ResultAdmissionService.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final WorkflowFeedbackReaders readers = mock(WorkflowFeedbackReaders.class);
    private final FeedbackPreparationStore feedback = mock(FeedbackPreparationStore.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final WorkflowFeedback service = new WorkflowFeedback(
            mock(OwnerScope.class),
            admission,
            reviews,
            mock(AttemptCopyReceipts.class),
            mock(EvidenceFileReads.class),
            readers,
            mock(FeedbackHistoryQuery.class),
            mock(ResultHistoryQuery.class),
            feedback,
            JSON,
            Clock.fixed(NOW, ZoneOffset.UTC),
            new ReviewFeedbackWriting(meters));

    @BeforeEach
    void setup() {
        job.setWorkspaceId(attempt.workspaceId());
        job.setReviewId(reviewId);
        when(admission.ownedJob(attempt)).thenReturn(job);
        when(reviews.findByIdAndWorkspaceId(reviewId, attempt.workspaceId())).thenReturn(Optional.of(review));
    }

    @Test
    void shouldRefuseAReaderThatThisReviewDidNotGive() {
        var elsewhere = AfterReview.readerId(UUID.randomUUID(), 3L, AfterReview.Place.PAGE);
        var answer = JSON.createObjectNode().put("nothing", true);

        assertThatThrownBy(() -> service.check(attempt, elsewhere, answer, () -> {}))
                .isInstanceOf(JobDeliveryException.class);
        assertThatThrownBy(() -> service.store(
                        attempt,
                        () -> new AfterReview.Pieces(List.of(new AfterReview.Piece(elsewhere, answer))),
                        (reader, value) -> true,
                        () -> {}))
                .isInstanceOf(JobDeliveryException.class);
        assertThat(review.getFeedbackWriting()).isNull();
        verifyNoInteractions(feedback);
    }

    @Test
    void shouldRecordAnEmptyWorkAnswerAndKeepItsTimeOnRepeat() {
        var reader = new AfterReview.Reader(
                AfterReview.readerId(reviewId, 3L, AfterReview.Place.WORK),
                "3",
                AfterReview.Place.WORK,
                List.of(),
                List.of());
        var entry = new WorkflowFeedbackReaders.Entry(3, reader, List.of(), Set.of(), Set.of(), List.of(), null);
        when(readers.read(job, true)).thenReturn(List.of(entry));
        when(readers.read(job, false)).thenReturn(List.of(entry));
        assertThat(service.readers(attempt, () -> {})).containsExactly(reader);
        var answer = JSON.createObjectNode().put("nothing", true);
        service.store(
                attempt,
                () -> new AfterReview.Pieces(List.of(new AfterReview.Piece(reader.id(), answer))),
                (id, value) -> id.equals(reader.id()) && value.equals(answer),
                () -> {});

        service.store(
                attempt,
                () -> new AfterReview.Failure("MODEL_FAILED", "The model stopped.", null),
                (id, value) -> false,
                () -> {});
        assertThat(review.getFeedbackWriting()).isEqualTo(FeedbackWriting.NOTHING_TO_SAY);
        assertThat(review.getWorkFeedbackAt()).isEqualTo(NOW);
        assertThat(service.readers(attempt, () -> {})).isEmpty();
        verifyNoInteractions(feedback);
    }

    @Test
    void shouldCountACommittedFailureOnceAndKeepSavedResults() {
        job.setCapture(JSON.createObjectNode().put("answerAttempt", 0));
        var counter = meters.get("practice.review.feedback.failed").counter();
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.store(
                    attempt,
                    () -> new AfterReview.Failure("MODEL_FAILED", "The model stopped.", null),
                    (id, value) -> false,
                    () -> {});
            service.store(
                    attempt,
                    () -> new AfterReview.Failure("TIME", "The review timed out.", null),
                    (id, value) -> false,
                    () -> {});
            assertThat(counter.count()).isZero();
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            assertThat(counter.count()).isEqualTo(1);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertThat(review.getFeedbackWriting()).isEqualTo(FeedbackWriting.FAILED);
        assertThat(review.getWorkFeedbackAt()).isNull();
        assertThat(job.getCapture()).isEqualTo(JSON.createObjectNode().put("answerAttempt", 0));
        verifyNoInteractions(feedback);
    }
}
