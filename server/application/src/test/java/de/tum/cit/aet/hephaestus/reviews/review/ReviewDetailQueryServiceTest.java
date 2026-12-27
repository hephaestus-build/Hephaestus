package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageSnapshot;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewDetailQueryServiceTest {
    /** The live part is read first, so the content can end before the rest of the detail is read. */
    @Test
    void shouldKeepOnlyTheStatusAndTheCursorWhenTheContentEndsAfterTheLivePartWasRead() {
        var id = UUID.randomUUID();
        var review = mock(Review.class);
        when(review.getId()).thenReturn(id);
        var live = mock(ReviewLiveQueryService.class);
        when(live.require(any()))
                .thenReturn(new ReviewLiveDTO(
                        "early",
                        ReviewStatus.FAILED,
                        false,
                        ReviewStopReason.CANCELLED,
                        List.of(new ReviewLivePracticeDTO(
                                "tests", "Tests", ReviewPracticeStatus.DONE, "SOME_REASON", 3, 3))));
        var ended = mock(ReviewSummaryDTO.class);
        when(ended.contentState()).thenReturn(ReviewContentState.UNAVAILABLE);
        var summaries = mock(ReviewSummaryQueryService.class);
        when(summaries.require(1L, id)).thenReturn(review);
        when(summaries.summaries(eq(1L), any(), eq(true))).thenReturn(Map.of(id, ended));
        var runtime = mock(ReviewRuntimeQuery.class);
        when(runtime.usage(anyLong(), any())).thenReturn(new ReviewUsageSnapshot(null, false, 0, 0, 0, List.of()));

        var detail = new ReviewDetailQueryService(live, summaries, mock(ReviewReferences.class), runtime)
                .memberDetail(1L, id, 2L);

        assertThat(detail.live()).isEqualTo(new ReviewLiveDTO("early", ReviewStatus.FAILED, false, null, List.of()));
    }
}
