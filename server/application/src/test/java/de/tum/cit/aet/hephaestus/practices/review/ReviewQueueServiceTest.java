package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewQueueJob;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewQueueSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReviewQueueServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private final Instant now = Instant.parse("2026-11-15T10:00:00Z");
    private final ReviewRuntimeQuery runtime = mock(ReviewRuntimeQuery.class);
    private final ProductReferenceQuery references = mock(ProductReferenceQuery.class);
    private final ReviewProgressService progress = mock(ReviewProgressService.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewContentStates states = mock(ReviewContentStates.class);
    private final TeamReaders readers = mock(TeamReaders.class);
    private final ReviewQueueService service = new ReviewQueueService(
            runtime, references, Clock.fixed(now, ZoneOffset.UTC), progress, reviews, states, readers);

    @BeforeEach
    void queueOneReviewOfOnePersonsWork() {
        var review = UUID.randomUUID();
        var job = new ReviewQueueJob(UUID.randomUUID(), review, 5L, ReviewJobStatus.QUEUED, false, now);
        when(reviews.findReadableActiveIds(eq(WORKSPACE), any())).thenReturn(Set.of(review));
        when(runtime.queue(WORKSPACE, now, ReviewQueueService.HEAD_SIZE, Set.of(review)))
                .thenReturn(new ReviewQueueSnapshot(now, 0, 1, now, 0, List.of(job), 0, 0));
        when(references.items(eq(WORKSPACE), anyCollection())).thenReturn(Map.of(5L, item()));
        when(progress.progress(anyLong(), any())).thenReturn(Map.of());
        when(states.forReader(eq(WORKSPACE), anyCollection())).thenReturn(Map.of(review, ReviewContentState.SHOWN));
    }

    /** ADR 0125: the queue shows the waiting work, never whose work it is. */
    @Test
    void shouldShowTheWaitingWorkAndReadNoPerson() {
        assertThat(service.queue(WORKSPACE).head().getFirst().item().url())
                .isEqualTo("https://example.test/project/pull/5");
        verify(references, never()).developers(anyLong(), anyCollection());
        verify(references, never()).accounts(anyLong(), anyCollection());
    }

    /** A job whose review row is gone, or of another workspace, names no work: it reads as a team review would. */
    @Test
    void shouldNameNoWorkForAJobWhoseReviewWasNotRead() {
        when(states.forReader(eq(WORKSPACE), anyCollection())).thenReturn(Map.of());

        var item = service.queue(WORKSPACE).head().getFirst().item();

        assertThat(item.label()).isEqualTo(ReviewContentStates.WITHHELD_LABEL);
        assertThat(item.title()).isNull();
        assertThat(item.url()).isNull();
    }

    private static ItemRefDTO item() {
        return new ItemRefDTO(
                "5",
                "scm.pull_request",
                null,
                IntegrationKind.GITHUB,
                "#5",
                "A change",
                "https://example.test/project/pull/5",
                "example/project",
                null,
                null);
    }

    /** ADR 0172 decision 1: two reads around one finished review must not tell when it finished. */
    @Test
    void shouldShowNoCountOfOneToFourFinishedReviews() {
        for (long finished : new long[] {1, 4}) {
            when(runtime.queue(eq(WORKSPACE), eq(now), eq(ReviewQueueService.HEAD_SIZE), any()))
                    .thenReturn(new ReviewQueueSnapshot(now, 0, 0, null, 0, List.of(), finished, finished));
            var queue = service.queue(WORKSPACE);
            assertThat(queue.finishedLastHour()).as("%d", finished).isNull();
            assertThat(queue.finishedLastDay()).as("%d", finished).isNull();
            assertThat(queue.finishedPerHourLastDay()).as("%d", finished).isNull();
        }
        when(runtime.queue(eq(WORKSPACE), eq(now), eq(ReviewQueueService.HEAD_SIZE), any()))
                .thenReturn(new ReviewQueueSnapshot(now, 0, 0, null, 0, List.of(), 0, 48));
        var queue = service.queue(WORKSPACE);
        assertThat(queue.finishedLastHour()).isZero();
        assertThat(queue.finishedLastDay()).isEqualTo(48);
        assertThat(queue.finishedPerHourLastDay()).isEqualTo(2.0);
    }
}
