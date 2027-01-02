package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewFeedbackTabCount;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.OpenWork;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ReviewFeedbackTabCountAdapterTest extends BaseUnitTest {

    private static final long WS = 7L;
    private static final long READER = 9L;

    private final FeedbackReadService reads = mock(FeedbackReadService.class);
    private final CheckReaders readers = mock(CheckReaders.class);
    private final ReviewFeedbackTabCount tab = new ReviewFeedbackTabCountAdapter(reads, readers);

    @Test
    void shouldCountTheStaffTabWithOnlyTheScopeOfTheReviewPage() {
        var review = UUID.randomUUID();
        var from = Instant.parse("2026-12-01T00:00:00Z");
        var to = Instant.parse("2026-12-02T00:00:00Z");
        when(readers.withQuotes(eq(WS), eq(READER), any())).thenAnswer(call -> {
            Function<QuoteAccess, Long> read = call.getArgument(2);
            return read.apply(OpenWork.ALL);
        });
        when(reads.count(eq(WS), any(), eq(OpenWork.ALL))).thenReturn(5L);

        var found =
                tab.count(WS, READER, new ReviewFeedbackTabCount.Scope(review, 11L, "github.issue", "tests", from, to));

        var filter = ArgumentCaptor.forClass(FeedbackQueryFilter.class);
        verify(reads).count(eq(WS), filter.capture(), eq(OpenWork.ALL));
        assertThat(found).isEqualTo(5L);
        assertThat(filter.getValue())
                .isEqualTo(new FeedbackQueryFilter(review, 11L, "github.issue", "tests", null, null, null, from, to));
    }
}
