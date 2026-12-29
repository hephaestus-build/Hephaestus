package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackTabCount;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ReviewFeedbackTabCountAdapterTest extends BaseUnitTest {

    private static final long WS = 7L;

    private final FeedbackReadService reads = mock(FeedbackReadService.class);
    private final ReviewFeedbackTabCount tab = new ReviewFeedbackTabCountAdapter(reads);

    @Test
    void shouldCountTheStaffTabWithOnlyTheScopeOfTheReviewPage() {
        var review = UUID.randomUUID();
        var from = Instant.parse("2026-12-01T00:00:00Z");
        var to = Instant.parse("2026-12-02T00:00:00Z");
        when(reads.count(eq(WS), any())).thenReturn(5L);

        var found =
                tab.count(WS, new ReviewFeedbackTabCount.Scope(review, 11L, "scm.issue", "tests", "core", from, to));

        var filter = ArgumentCaptor.forClass(FeedbackQueryFilter.class);
        verify(reads).count(eq(WS), filter.capture());
        assertThat(found).isEqualTo(5L);
        assertThat(filter.getValue())
                .isEqualTo(new FeedbackQueryFilter(
                        review,
                        11L,
                        "scm.issue",
                        "tests",
                        "core",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        from,
                        to,
                        null,
                        null));
    }
}
