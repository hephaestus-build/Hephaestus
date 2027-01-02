package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchSkipReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;

class ReviewBatchSubmitterTest extends BaseUnitTest {
    private static final ItemRef PULL_REQUEST = new ItemRef(1, 7, new ItemKind("github.pull_request"), null);

    final ProductItemQuery items = mock(ProductItemQuery.class);
    final ReviewService reviews = mock(ReviewService.class);
    final ReviewRepository ledger = mock(ReviewRepository.class);
    final ReviewBatchSubmitter submitter = new ReviewBatchSubmitter(items, reviews, ledger);

    @Test
    void missingItemIsSkipped() {
        var batch = batch();
        when(items.find(1, 7)).thenReturn(Optional.empty());
        assertThat(submitter.offer(batch, 7))
                .isEqualTo(new ReviewBatchSubmitter.SubmissionOutcome.Skipped(ReviewBatchSkipReason.ITEM_NOT_VISIBLE));
        verifyNoInteractions(reviews);
    }

    @Test
    void datedWorkUsesBackfillOriginWithoutASyntheticEvent() {
        assertRequest(ReviewBatchOrigin.BACKFILL, ReviewOrigin.BACKFILL);
    }

    @Test
    void datedWorkUsesScheduleOrigin() {
        assertRequest(ReviewBatchOrigin.SCHEDULE, ReviewOrigin.SCHEDULE);
    }

    void assertRequest(ReviewBatchOrigin origin, ReviewOrigin expected) {
        var batch = batch();
        batch.setOrigin(origin);
        var ref = PULL_REQUEST;
        when(items.find(1, 7)).thenReturn(Optional.of(ref));
        var id = UUID.randomUUID();
        when(reviews.request(ArgumentMatchers.any())).thenReturn(id);
        assertThat(submitter.offer(batch, 7)).isEqualTo(new ReviewBatchSubmitter.SubmissionOutcome.Submitted());
        var capture = ArgumentCaptor.forClass(ReviewRequest.class);
        verify(reviews).request(capture.capture());
        var request = capture.getValue();
        assertThat(request.kind()).isEqualTo(ReviewKind.ITEM);
        assertThat(request.origin()).isEqualTo(expected);
        assertThat(request.eventId()).isNull();
        assertThat(request.batchId()).isEqualTo(batch.getId());
        assertThat(request.requestKey()).isNull();
        assertThat(request.requestDigest()).isNull();
    }

    ReviewBatch batch() {
        return ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .kind("github.pull_request")
                .origin(ReviewBatchOrigin.BACKFILL)
                .build();
    }

    @ParameterizedTest
    @CsvSource({"REQUEST_CONFLICT,REQUEST_CONFLICT", "ITEM_INELIGIBLE,ITEM_INELIGIBLE"})
    void shouldRecordTheReasonWhenTheRefusalHasNoEventReason(
            ReviewRequestRejected.Reason reason, ReviewBatchSkipReason expected) {
        assertThat(refusal(reason)).isEqualTo(new ReviewBatchSubmitter.SubmissionOutcome.Skipped(expected));
    }

    @ParameterizedTest
    @CsvSource({
        "NO_ACTIVE_PRACTICE,NO_ACTIVE_PRACTICE",
        "OUT_OF_REVIEW_SCOPE,OUT_OF_REVIEW_SCOPE",
        "BOT_AUTHOR,BOT_AUTHOR",
        "MEMBER_AI_DECLINED,NO_ACTIVE_PRACTICE",
        "CONSENT_WITHHELD,ITEM_INELIGIBLE",
        "COMMIT_AUTHOR_UNKNOWN,ITEM_INELIGIBLE",
        "COMMITS_UNREADABLE,SOURCE_UNAVAILABLE"
    })
    void shouldRecordTheEventReasonOfAnIneligibleItem(ReviewRequestReason eventReason, ReviewBatchSkipReason expected) {
        var refusal = new ReviewRequestRejected(
                ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.NO_PRACTICE, eventReason);
        assertThat(offerRefusedWith(refusal)).isEqualTo(new ReviewBatchSubmitter.SubmissionOutcome.Skipped(expected));
    }

    @Test
    void shouldDeferWithoutARequestWhenTheProviderPausesTheTool() {
        when(items.find(1, 7)).thenReturn(Optional.of(PULL_REQUEST));
        when(items.toolPaused(PULL_REQUEST)).thenReturn(true);

        assertThat(submitter.offer(batch(), 7)).isEqualTo(new ReviewBatchSubmitter.SubmissionOutcome.Deferred());
        verifyNoInteractions(reviews);
    }

    @ParameterizedTest
    @MethodSource("unreadWork")
    void shouldDeferWhenThePauseStartsWhileTheRequestReadsTheWork(RuntimeException unread) {
        when(items.toolPaused(PULL_REQUEST)).thenReturn(false, true);

        assertThat(offerRefusedWith(unread)).isEqualTo(new ReviewBatchSubmitter.SubmissionOutcome.Deferred());
    }

    static Stream<RuntimeException> unreadWork() {
        return Stream.of(
                new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "SCM credentials are unavailable"),
                new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                        ReviewRefusal.NO_PRACTICE,
                        ReviewRequestReason.COMMITS_UNREADABLE));
    }

    @ParameterizedTest
    @CsvSource({"SOURCE_NOT_READY,false", "STORED_RECORD_INVALID,true"})
    void shouldFailTheItemWhenAPauseDoesNotExplainTheUnreadWork(ItemCaptureCode code, boolean paused) {
        when(items.toolPaused(PULL_REQUEST)).thenReturn(false, paused);
        var unread = new ItemCaptureException(code, "The work cannot be read");

        assertThatThrownBy(() -> offerRefusedWith(unread)).isSameAs(unread);
    }

    @Test
    void shouldPauseTheBatchWhenTheWorkspaceHasNoReadyModel() {
        assertThat(refusal(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE))
                .isEqualTo(
                        new ReviewBatchSubmitter.SubmissionOutcome.Paused(ReviewBatchPauseReason.REVIEW_MODEL_UNBOUND));
    }

    private ReviewBatchSubmitter.SubmissionOutcome refusal(ReviewRequestRejected.Reason reason) {
        return offerRefusedWith(
                switch (reason) {
                    // A refusal of the request (422) names its ReviewRefusal.
                    case ITEM_INELIGIBLE -> new ReviewRequestRejected(reason, ReviewRefusal.NO_PRACTICE);
                    default -> new ReviewRequestRejected(reason, "Unavailable");
                });
    }

    private ReviewBatchSubmitter.SubmissionOutcome offerRefusedWith(RuntimeException refusal) {
        var batch = batch();
        when(items.find(1, 7)).thenReturn(Optional.of(PULL_REQUEST));
        when(reviews.request(ArgumentMatchers.any())).thenThrow(refusal);
        return submitter.offer(batch, 7);
    }
}
