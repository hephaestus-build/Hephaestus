package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewQueueJob;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewQueueSnapshot;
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
    private static final long READER = 2L;
    private final Instant now = Instant.parse("2026-11-15T10:00:00Z");
    private final ReviewRuntimeQuery runtime = mock(ReviewRuntimeQuery.class);
    private final ProductReferenceQuery references = mock(ProductReferenceQuery.class);
    private final ReviewProgressService progress = mock(ReviewProgressService.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewQueueService service =
            new ReviewQueueService(runtime, references, Clock.fixed(now, ZoneOffset.UTC), progress, reviews);

    @BeforeEach
    void queueOneReviewOfOnePersonsWork() {
        var review = UUID.randomUUID();
        var job = new ReviewQueueJob(UUID.randomUUID(), review, 5L, ReviewJobStatus.QUEUED, now);
        when(reviews.findReadableActiveIds(WORKSPACE, READER)).thenReturn(Set.of(review));
        when(runtime.queue(WORKSPACE, now, ReviewQueueService.HEAD_SIZE, Set.of(review)))
                .thenReturn(new ReviewQueueSnapshot(now, 0, 1, now, List.of(job), 0, 0));
        when(references.items(eq(WORKSPACE), anyCollection())).thenReturn(Map.of(5L, item()));
        when(progress.progress(anyLong(), any())).thenReturn(Map.of());
        var shown =
                Review.builder().id(review).audience(ReviewAudience.PERSONAL).build();
        when(reviews.findByWorkspaceIdAndIdIn(eq(WORKSPACE), anyCollection())).thenReturn(List.of(shown));
    }

    /** ADR 0125: the queue shows the waiting work, never whose work it is. */
    @Test
    void shouldShowTheWaitingWorkAndReadNoPerson() {
        assertThat(((ProviderReference.Visible) service.queue(WORKSPACE, READER)
                                .head()
                                .getFirst()
                                .item()
                                .reference())
                        .url())
                .isEqualTo("https://example.test/project/pull/5");
        verify(references, never()).developers(anyLong(), anyCollection());
        verify(references, never()).accounts(anyLong(), anyCollection());
    }

    /** A job whose review row is gone, or of another workspace, names no work: it reads as a board review would. */
    @Test
    void shouldNameNoWorkForAJobWhoseReviewWasNotRead() {
        when(reviews.findByWorkspaceIdAndIdIn(eq(WORKSPACE), anyCollection())).thenReturn(List.of());

        var item = service.queue(WORKSPACE, READER).head().getFirst().item();

        assertThat(item.reference()).isEqualTo(ProviderReference.UNAVAILABLE);
    }

    private static ItemRefDTO item() {
        return new ItemRefDTO(
                "5",
                "github.pull_request",
                null,
                null,
                new ProviderReference.Visible(
                        "AVAILABLE",
                        "5",
                        "github.pull_request",
                        ProviderReference.Origin.connection(1L, IntegrationKind.GITHUB, null),
                        new ProviderReference.Noun("work", "work"),
                        "#5",
                        "A change",
                        null,
                        "https://example.test/project/pull/5",
                        null,
                        null,
                        null,
                        new ProviderReference.VisiblePlace(
                                "AVAILABLE",
                                "10",
                                "github.repository",
                                ProviderReference.Origin.connection(1L, IntegrationKind.GITHUB, null),
                                new ProviderReference.Noun("repository", "repositories"),
                                null,
                                null,
                                "example/project",
                                null,
                                null,
                                null,
                                null)));
    }
}
