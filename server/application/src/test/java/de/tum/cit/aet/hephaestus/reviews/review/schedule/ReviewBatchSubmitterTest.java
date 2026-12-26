package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchSkipReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopesFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryFetchException;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.eclipse.jgit.api.errors.TransportException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;

class ReviewBatchSubmitterTest extends BaseUnitTest {
    private static final ItemRef PULL_REQUEST = new ItemRef(1, 7, new ItemKind("scm.pull_request"), 7L, null, null);

    final ProductItemQuery items = mock(ProductItemQuery.class);
    final ReviewService reviews = mock(ReviewService.class);
    final ReviewRepository ledger = mock(ReviewRepository.class);
    final ReviewBatchSubmitter submitter =
            new ReviewBatchSubmitter(items, reviews, ledger, ScanScopesFixtures.repositories());

    @Test
    void missingItemIsSkipped() {
        var batch = batch();
        when(items.find(1, 7)).thenReturn(Optional.empty());
        assertThat(submitter.offer(batch, 7, null))
                .isEqualTo(new ReviewBatchSubmitter.SubmissionOutcome.Skipped(ReviewBatchSkipReason.ITEM_NOT_VISIBLE));
        verifyNoInteractions(reviews);
    }

    @Test
    void datedWorkUsesBackfillOriginWithoutASyntheticEvent() {
        assertRequest("scm.pull_request", ReviewBatchOrigin.BACKFILL, ReviewKind.ITEM, ReviewOrigin.BACKFILL, null);
    }

    @Test
    void repositoryUsesScanAndTheReservedScheduleBudget() {
        assertRequest(
                "scm.repository",
                ReviewBatchOrigin.SCHEDULE,
                ReviewKind.SCAN,
                ReviewOrigin.SCHEDULE,
                new BigDecimal("2.0000"));
    }

    void assertRequest(
            String kind,
            ReviewBatchOrigin origin,
            ReviewKind reviewKind,
            ReviewOrigin expected,
            @Nullable BigDecimal reserved) {
        var batch = batch();
        batch.setOrigin(origin);
        batch.setBudgetUsd(reserved);
        var ref = new ItemRef(1, 7, new ItemKind(kind), 7L, null, null);
        when(items.find(1, 7)).thenReturn(Optional.of(ref));
        var id = UUID.randomUUID();
        when(reviews.request(ArgumentMatchers.any())).thenReturn(id);
        assertThat(submitter.offer(batch, 7, reserved))
                .isEqualTo(new ReviewBatchSubmitter.SubmissionOutcome.Submitted());
        var capture = ArgumentCaptor.forClass(ReviewRequest.class);
        verify(reviews).request(capture.capture());
        var request = capture.getValue();
        assertThat(request.kind()).isEqualTo(reviewKind);
        assertThat(request.origin()).isEqualTo(expected);
        assertThat(request.eventId()).isNull();
        assertThat(request.batchId()).isEqualTo(batch.getId());
        assertThat(request.requestKey()).isNull();
        assertThat(request.requestDigest()).isNull();
        if (reserved == null) assertThat(request.budgetUsd()).isNull();
        else assertThat(request.budgetUsd()).isEqualByComparingTo(reserved);
    }

    ReviewBatch batch() {
        return ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .kind("scm.pull_request")
                .origin(ReviewBatchOrigin.BACKFILL)
                .build();
    }

    @ParameterizedTest
    @CsvSource({
        "SOURCE_UNAVAILABLE,SOURCE_UNAVAILABLE",
        "REQUEST_CONFLICT,REQUEST_CONFLICT",
        "REF_UNSUPPORTED,REF_UNSUPPORTED",
        "ITEM_INELIGIBLE,ITEM_INELIGIBLE"
    })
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

        assertThat(submitter.offer(batch(), 7, null)).isEqualTo(new ReviewBatchSubmitter.SubmissionOutcome.Deferred());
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
                refusedFetch(),
                new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                        ReviewRefusal.NO_PRACTICE,
                        ReviewRequestReason.COMMITS_UNREADABLE));
    }

    /** Another server can hold a cached token when the suspension begins, and GitHub then refuses the fetch. */
    private static RepositoryFetchException refusedFetch() {
        return new RepositoryFetchException(new TransportException("not authorized"), true);
    }

    @Test
    void shouldFailTheItemWhenTheFetchFailsWithoutAPause() {
        var refused = refusedFetch();

        assertThatThrownBy(() -> offerRefusedWith(refused)).isSameAs(refused);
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
                    case ITEM_INELIGIBLE, REF_UNSUPPORTED ->
                        new ReviewRequestRejected(reason, ReviewRefusal.NO_PRACTICE);
                    default -> new ReviewRequestRejected(reason, "Unavailable");
                });
    }

    private ReviewBatchSubmitter.SubmissionOutcome offerRefusedWith(RuntimeException refusal) {
        var batch = batch();
        when(items.find(1, 7)).thenReturn(Optional.of(PULL_REQUEST));
        when(reviews.request(ArgumentMatchers.any())).thenThrow(refusal);
        return submitter.offer(batch, 7, null);
    }
}
