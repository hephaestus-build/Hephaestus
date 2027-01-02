package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrierRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewWorkflowDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewUsageSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.RunSummaries;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflowState;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewDetailQueryServiceTest {
    /** The live part is read first, so the content can end before the rest of the detail is read. */
    @Test
    void shouldKeepOnlyTheStatusWhenTheContentEndsAfterTheLivePartWasRead() {
        var id = UUID.randomUUID();
        var review = mock(Review.class);
        when(review.getId()).thenReturn(id);
        var live = mock(ReviewLiveQueryService.class);
        when(live.require(any()))
                .thenReturn(new ReviewLiveDTO(
                        ReviewStatus.FAILED,
                        false,
                        ReviewStopReason.CANCELLED,
                        List.of(new ReviewWorkflowDTO("tests", "Tests", ReviewWorkflowState.WITHHELD, "SOME_REASON")),
                        List.of()));
        var ended = mock(ReviewSummaryDTO.class);
        when(ended.contentState()).thenReturn(ReviewContentState.HIDDEN);
        var summaries = mock(ReviewSummaryQueryService.class);
        when(summaries.require(1L, id)).thenReturn(review);
        when(summaries.summary(review, Map.of())).thenReturn(ended);
        var runtime = mock(ReviewRuntimeQuery.class);
        when(runtime.usage(anyLong(), any())).thenReturn(new ReviewUsageSnapshot(null, false, 0, 0, 0, List.of()));

        var detail = new ReviewDetailQueryService(
                        live,
                        summaries,
                        runtime,
                        mock(ReviewReferences.class),
                        mock(RunSummaries.class),
                        new ReviewRequestTransactions(
                                mock(ConversationContextShare.class),
                                mock(ItemIndexService.class),
                                mock(OwnerScope.class),
                                mock(MaintenanceBarrierRepository.class)))
                .detailForRequester(1L, id, 2L);

        assertThat(detail.live()).isEqualTo(new ReviewLiveDTO(ReviewStatus.FAILED, false, null, List.of(), List.of()));
    }
}
