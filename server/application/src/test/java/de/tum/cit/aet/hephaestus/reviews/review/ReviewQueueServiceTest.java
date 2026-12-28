package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewQueueDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueJob;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private final ReviewContentStates states = mock(ReviewContentStates.class);
    private final TeamReaders readers = mock(TeamReaders.class);
    private final ReviewItemRepository assignments = mock(ReviewItemRepository.class);
    private final WorkItems work = mock(WorkItems.class);
    private final RepositoryReadAccess repositories = mock(RepositoryReadAccess.class);
    private final UUID review = UUID.randomUUID();
    private final ReviewQueueJob job =
            new ReviewQueueJob(UUID.randomUUID(), review, 5L, ReviewJobStatus.QUEUED, false, now, false, null);
    private final ReviewQueueService service = new ReviewQueueService(
            runtime,
            references,
            Clock.fixed(now, ZoneOffset.UTC),
            progress,
            reviews,
            states,
            readers,
            mock(ReviewSummaryQueryService.class),
            assignments,
            work,
            repositories,
            mock(OwnerScope.class));

    @BeforeEach
    void queueOneReviewOfOnePersonsWork() {
        when(work.repositorySources(WORKSPACE, Set.of(5L))).thenReturn(Map.of(5L, 10L));
        when(reviews.findReadableActiveIds(eq(WORKSPACE), any(), eq(READER))).thenReturn(Set.of(review));
        when(runtime.queue(WORKSPACE, now, ReviewQueueService.HEAD_SIZE, Set.of(review)))
                .thenReturn(new ReviewQueueSnapshot(now, 0, 1, now, 0, List.of(job), 0, 0));
        when(references.items(eq(WORKSPACE), anyCollection())).thenReturn(Map.of(5L, item()));
        when(progress.progress(anyLong(), any())).thenReturn(Map.of());
        when(states.forReader(eq(WORKSPACE), anyCollection())).thenReturn(Map.of(review, ReviewContentState.SHOWN));
    }

    @Test
    void shouldNameThePersonWhoseWorkIsReviewedWhenTheRepositoryIsReadable() {
        when(repositories.confirmedForAll(eq(WORKSPACE), eq(Set.of(10L)), any()))
                .thenReturn(Set.of(10L));
        var subject = mock(ReviewItemRepository.Subject.class);
        when(subject.getReviewId()).thenReturn(review);
        when(subject.getPerson()).thenReturn(3L);
        when(assignments.subjects(WORKSPACE, Set.of(review))).thenReturn(List.of(subject));
        var person = new ReviewPersonDTO("3", "Alex", null, null);
        when(references.developers(WORKSPACE, List.of(3L))).thenReturn(Map.of(3L, person));
        var result = withProfile();
        var row = result.head().getFirst();
        assertThat(Objects.requireNonNull(result.profile()).next()).containsExactly(row);
        assertThat(row.item().url()).isEqualTo("https://example.test/project/pull/5");
        assertThat(row.people()).containsExactly(person);
    }

    @Test
    void shouldReadNoPersonAndOmitWorkWhenRepositoryAccessIsUnknown() {
        var result = withProfile();
        assertThat(result.head()).isEmpty();
        assertThat(Objects.requireNonNull(result.profile()).next()).isEmpty();
        verify(references, never()).developers(anyLong(), anyCollection());
    }

    @Test
    void shouldReadNoPersonWhenTheReviewIsGone() {
        when(repositories.confirmedForAll(eq(WORKSPACE), eq(Set.of(10L)), any()))
                .thenReturn(Set.of(10L));
        when(states.forReader(eq(WORKSPACE), anyCollection())).thenReturn(Map.of());
        assertThat(service.queue(WORKSPACE, READER).head()).isEmpty();
        verify(references, never()).developers(anyLong(), anyCollection());
    }

    @Test
    void countsWaitsBeyondTheMeasuredRangeInsteadOfUsingFiveMinutes() {
        var range = mock(ReviewFlowQueries.Range.class);
        when(range.getStage()).thenReturn("WAITING");
        when(range.getSlow()).thenReturn(94.5);
        when(reviews.stageRanges(eq(WORKSPACE), any(), any(), eq(now))).thenReturn(List.of(range));
        var group = mock(ReviewRepository.QueueGroup.class);
        when(group.getState()).thenReturn("WAITING");
        when(group.getOperation()).thenReturn("REVIEW");
        when(group.getOldest()).thenReturn(now.minusSeconds(150));
        when(group.getAmount()).thenReturn(3L);
        when(group.getLonger()).thenReturn(2L);
        when(reviews.queueGroups(eq(WORKSPACE), any(), eq(now), any(), any(), eq(now.minusMillis(94500))))
                .thenReturn(List.of(group));
        var stage =
                Objects.requireNonNull(withProfile().profile()).flow().stages().getFirst();
        assertThat(stage.amount()).isEqualTo(3L);
        assertThat(stage.aboveUsual()).isEqualTo(2L);
    }

    private ReviewQueueDTO withProfile() {
        when(runtime.nextJobs(WORKSPACE, now, Set.of(review), 3)).thenReturn(List.of(job));
        when(reviews.traffic(eq(WORKSPACE), any(), eq(now.minusSeconds(21600)), eq(now)))
                .thenReturn(Collections.nCopies(6, mock(ReviewFlowQueries.Hour.class)));
        return service.queue(WORKSPACE, READER, true);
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
}
