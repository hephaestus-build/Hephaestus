package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.WorkflowFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackWriting;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackWriting;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class WorkflowFeedbackTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private static final JsonMapper JSON = new JsonMapper();

    private final UUID reviewId = UUID.randomUUID();
    private final AdmissionIdentity attempt = new AdmissionIdentity(UUID.randomUUID(), 1, 0, UUID.randomUUID());
    private final Review review =
            Review.builder().id(reviewId).itemKind("scm.pull_request").build();
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final ResultAdmissionService admission = mock(ResultAdmissionService.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final WorkflowFeedbackReaders readers = mock(WorkflowFeedbackReaders.class);
    private final WorkflowFeedbackEarlier occurrences = mock(WorkflowFeedbackEarlier.class);
    private final WorkflowFeedbackStore feedback = mock(WorkflowFeedbackStore.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final WorkflowFeedback service = new WorkflowFeedback(
            mock(OwnerScope.class),
            admission,
            reviews,
            mock(AttemptCopyReceipts.class),
            mock(EvidenceFileReads.class),
            readers,
            mock(FeedbackHistoryQuery.class),
            mock(FeedbackRepository.class),
            feedback,
            JSON,
            occurrences,
            new ReviewFeedbackWriting(meters, Clock.fixed(NOW, ZoneOffset.UTC)));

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

        assertThatThrownBy(() -> service.check(attempt.feedback(), elsewhere, answer, () -> {}))
                .isInstanceOf(JobDeliveryException.class);
        assertThatThrownBy(() -> service.store(
                        attempt.feedback(),
                        () -> new AfterReview.Pieces(List.of(new AfterReview.Piece(elsewhere, answer))),
                        (reader, value) -> true,
                        id -> null,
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
                List.of(),
                null);
        var entry = new WorkflowFeedbackReaders.Entry(3, reader, List.of(), Set.of(), List.of(), null);
        when(readers.read(job, true)).thenReturn(List.of(entry));
        when(readers.read(job, false)).thenReturn(List.of(entry));
        assertThat(service.readers(attempt.feedback(), () -> {})).containsExactly(reader);
        var answer = JSON.createObjectNode().put("nothing", true);
        service.store(
                attempt.feedback(),
                () -> new AfterReview.Pieces(List.of(new AfterReview.Piece(reader.id(), answer))),
                (id, value) -> id.equals(reader.id()) && value.equals(answer),
                id -> null,
                () -> {});

        service.store(
                attempt.feedback(),
                () -> new AfterReview.Failure("MODEL_FAILED", "The model stopped.", null),
                (id, value) -> false,
                id -> null,
                () -> {});
        assertThat(review.getFeedbackWriting()).isEqualTo(FeedbackWriting.NOTHING_TO_SAY);
        assertThat(review.getWorkFeedbackAt()).isEqualTo(NOW);
        assertThat(service.readers(attempt.feedback(), () -> {})).isEmpty();
        verifyNoInteractions(feedback);
    }

    @Test
    void shouldRejectTheResultOfAnotherReaderBeforeWriting() {
        var ownResult = UUID.randomUUID();
        var peerResult = UUID.randomUUID();
        var reader = workReader(3, ownResult);
        when(readers.read(job, true)).thenReturn(List.of(reader, workReader(4, peerResult)));
        when(readers.read(job, false)).thenReturn(List.of(reader));
        service.readers(attempt.feedback(), () -> {});

        var answer = workAnswer(peerResult);
        assertThatThrownBy(
                        () -> service.check(attempt.feedback(), reader.reader().id(), answer, () -> {}))
                .isInstanceOf(JobDeliveryException.class)
                .hasMessage("Choose results from this reader.");
        assertThatThrownBy(() -> service.store(
                        attempt.feedback(),
                        () -> new AfterReview.Pieces(
                                List.of(new AfterReview.Piece(reader.reader().id(), answer))),
                        (id, value) -> true,
                        id -> null,
                        () -> {}))
                .isInstanceOf(JobDeliveryException.class)
                .hasMessage("Choose results from this reader.");
        assertThat(review.getFeedbackWriting()).isNull();
        verifyNoInteractions(feedback);
    }

    @Test
    void shouldWriteTheWorkAnswerOnlyOnceWhenTheFirstResponseIsLost() {
        var result = UUID.randomUUID();
        var entry = workReader(3, result);
        when(readers.read(job, true)).thenReturn(List.of(entry));
        when(readers.read(job, false)).thenReturn(List.of(entry));
        service.readers(attempt.feedback(), () -> {});

        var answer = workAnswer(result);
        var pieces = new AfterReview.Pieces(
                List.of(new AfterReview.Piece(entry.reader().id(), answer)));
        service.store(attempt.feedback(), () -> pieces, (id, value) -> true, id -> null, () -> {});
        service.store(attempt.feedback(), () -> pieces, (id, value) -> true, id -> null, () -> {});

        verify(feedback)
                .write(
                        eq(attempt.workspaceId()),
                        eq(reviewId),
                        argThat(drafts ->
                                drafts.size() == 1 && drafts.getFirst().copies().size() == 1));
        assertThat(review.getFeedbackWriting()).isEqualTo(FeedbackWriting.WRITTEN);
    }

    @Test
    void shouldLeaveOutAWithdrawnResultAndStillAcceptAnotherReader() {
        var lost = workReader(3, UUID.randomUUID());
        var result = UUID.randomUUID();
        var kept = workReader(4, result);
        when(readers.read(job, true)).thenReturn(List.of(lost, kept));
        when(readers.read(job, false)).thenReturn(List.of(kept));
        service.readers(attempt.feedback(), () -> {});

        var seen = new ArrayList<UUID>();
        var answer = JSON.createObjectNode().put("nothing", true);
        var pieces = new AfterReview.Pieces(List.of(
                new AfterReview.Piece(lost.reader().id(), answer),
                new AfterReview.Piece(kept.reader().id(), answer)));
        service.store(attempt.feedback(), () -> pieces, (id, value) -> seen.add(id), id -> null, () -> {});

        assertThat(seen).containsExactly(kept.reader().id());
        assertThat(review.getFeedbackWriting()).isEqualTo(FeedbackWriting.NOTHING_TO_SAY);
        assertThat(review.getWorkFeedbackAt()).isEqualTo(NOW);
        assertThat(Objects.requireNonNull(job.getCapture())
                        .path("feedbackOutcomes")
                        .path(lost.reader().id().toString())
                        .path("outcome")
                        .asString())
                .isEqualTo("WITHHELD");
        verifyNoInteractions(feedback);
    }

    @Test
    void shouldCountAReaderWithoutAnAnswerAndKeepTheOtherReadersFeedback() {
        var lost = workReader(3, UUID.randomUUID());
        var result = UUID.randomUUID();
        var kept = workReader(4, result);
        when(readers.read(job, true)).thenReturn(List.of(lost, kept));
        when(readers.read(job, false)).thenReturn(List.of(lost, kept));
        service.readers(attempt.feedback(), () -> {});
        var response = new AfterReview.Pieces(
                List.of(new AfterReview.Piece(kept.reader().id(), workAnswer(result))));
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.store(attempt.feedback(), () -> response, (id, value) -> true, id -> "TIME", () -> {});
            service.store(attempt.feedback(), () -> response, (id, value) -> true, id -> null, () -> {});
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertThat(review.getFeedbackWriting()).isEqualTo(FeedbackWriting.WRITTEN);
        var outcomes = Objects.requireNonNull(job.getCapture()).path("feedbackOutcomes");
        assertThat(outcomes.path(lost.reader().id().toString()).path("outcome").asString())
                .isEqualTo("FAILED");
        assertThat(outcomes.path(kept.reader().id().toString()).path("outcome").asString())
                .isEqualTo("WRITTEN");
        assertThat(meters.get("practice.review.feedback.failed")
                        .tag("reason", "TIME")
                        .counter()
                        .count())
                .isEqualTo(1);
        verify(feedback).write(eq(attempt.workspaceId()), eq(reviewId), argThat(drafts -> drafts.size() == 1));
    }

    @Test
    void shouldNotOfferOrStoreFeedbackForABackfillRetry() {
        review.setOrigin(ReviewOrigin.BACKFILL);

        assertThat(service.readers(attempt.feedback(), () -> {})).isEmpty();
        service.store(
                attempt.feedback(),
                () -> {
                    throw new AssertionError("A backfill has no feedback submission.");
                },
                (id, answer) -> true,
                id -> null,
                () -> {});
        service.modelUnavailable(attempt.workspaceId(), reviewId);

        assertThat(review.getFeedbackWriting()).isNull();
        verifyNoInteractions(readers, feedback);
    }

    @Test
    void shouldRecordTheCopiedPeopleOfOnlyTheSamePersonsWorkAdvice() {
        var workResult = UUID.randomUUID();
        var pageResult = UUID.randomUUID();
        var otherResult = UUID.randomUUID();
        var work = workReader(3, workResult);
        var page = pageReader(3, pageResult);
        var otherPage = pageReader(4, otherResult);
        var namedInWork = new PersonCopyIdentity("GITHUB", "https://github.com", "12", null);
        when(readers.read(job, true)).thenReturn(List.of(work, page, otherPage));
        when(readers.read(job, false)).thenReturn(List.of(work, page, otherPage));
        when(occurrences.copiedPeople(
                        eq(attempt.workspaceId()),
                        eq(3L),
                        argThat(plan -> plan.path("place").asString().equals("WORK"))))
                .thenReturn(List.of(namedInWork));
        service.readers(attempt.feedback(), () -> {});

        var pieces = new AfterReview.Pieces(List.of(
                new AfterReview.Piece(work.reader().id(), workAnswer(workResult)),
                new AfterReview.Piece(page.reader().id(), pageAnswer(pageResult)),
                new AfterReview.Piece(otherPage.reader().id(), pageAnswer(otherResult))));
        service.store(attempt.feedback(), () -> pieces, (id, value) -> true, id -> null, () -> {});

        verify(feedback)
                .write(
                        eq(attempt.workspaceId()),
                        eq(reviewId),
                        argThat(drafts -> drafts.stream()
                                                .filter(draft -> draft.page() != null)
                                                .count()
                                        == 2
                                && drafts.stream()
                                        .filter(draft -> draft.page() != null)
                                        .allMatch(draft -> Objects.requireNonNull(draft.copiedPeople())
                                                        .contains(namedInWork)
                                                == (draft.developerId() == 3))));
    }

    private WorkflowFeedbackReaders.Entry pageReader(long person, UUID id) {
        var result = workReader(person, id).reader().results();
        var reader = new AfterReview.Reader(
                AfterReview.readerId(reviewId, person, AfterReview.Place.PAGE),
                Long.toString(person),
                AfterReview.Place.PAGE,
                result,
                List.of(),
                List.of());
        return new WorkflowFeedbackReaders.Entry(person, reader, List.of(), Set.of(), List.of(), null);
    }

    private static ObjectNode pageAnswer(UUID id) {
        var answer = JSON.createObjectNode();
        answer.putArray("cards")
                .addObject()
                .put("practice", "clear-names")
                .put("title", "Name the outcome")
                .put("text", "Both changes hide the retry outcome.")
                .putArray("results")
                .add(id.toString());
        return answer;
    }

    private WorkflowFeedbackReaders.Entry workReader(long person, UUID id) {
        var result = new AfterReview.StoredResult(
                id,
                new AfterReview.Practice("clear-names", "Clear names", "Use clear names."),
                ResultOutcome.NOT_MET,
                "The change needs a clearer description.",
                List.of(),
                null,
                false);
        var reader = new AfterReview.Reader(
                AfterReview.readerId(reviewId, person, AfterReview.Place.WORK),
                Long.toString(person),
                AfterReview.Place.WORK,
                List.of(result),
                List.of(),
                null);
        return new WorkflowFeedbackReaders.Entry(person, reader, List.of(), Set.of(), List.of(), null);
    }

    private static ObjectNode workAnswer(UUID id) {
        var answer = JSON.createObjectNode().put("text", "Name the outcome this change helps a reader verify.");
        answer.putArray("results").add(id.toString());
        answer.putArray("notes");
        return answer;
    }

    @ParameterizedTest
    @ValueSource(strings = {"MODEL_FAILED", "LIMIT"})
    void shouldCountACommittedFailureOnceAndKeepSavedResults(String reason) {
        job.setCapture(JSON.createObjectNode().put("answerAttempt", 0));
        var bounded = ReviewFeedbackWriting.Failure.of(reason).name();
        var counter = meters.get("practice.review.feedback.failed")
                .tag("reason", bounded)
                .counter();
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.store(
                    attempt.feedback(),
                    () -> new AfterReview.Failure(reason, "The feedback step stopped.", null),
                    (id, value) -> false,
                    id -> null,
                    () -> {});
            service.store(
                    attempt.feedback(),
                    () -> new AfterReview.Failure("TIME", "The review timed out.", null),
                    (id, value) -> false,
                    id -> null,
                    () -> {});
            assertThat(counter.count()).isZero();
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            assertThat(counter.count()).isEqualTo(1);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertThat(review.getFeedbackWriting()).isEqualTo(FeedbackWriting.FAILED);
        assertThat(review.getWorkFeedbackAt()).isNull();
        assertThat(Objects.requireNonNull(job.getCapture())
                        .path("answerAttempt")
                        .asInt())
                .isZero();
        assertThat(Objects.requireNonNull(job.getCapture())
                        .path("feedbackFailure")
                        .path("reason")
                        .asString())
                .isEqualTo(bounded);
        verifyNoInteractions(feedback);
    }
}
