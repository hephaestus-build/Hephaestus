package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MyReviewsQueryServiceTest extends BaseUnitTest {
    @Test
    void includesAnAuthorsWorkEvenWhenNoPracticeNamesThem() {
        var items = mock(ReviewItemRepository.class);
        var developer = mock(CurrentDeveloperLookup.class);
        var live = mock(ReviewLiveQueryService.class);
        var access = mock(StandingWorkspaceAccess.class);
        var service = new MyReviewsQueryService(items, developer, live, mock(ProductReferenceQuery.class), access);
        when(developer.currentDeveloperIdElseThrow()).thenReturn(12L);
        when(access.isMember(11, 12)).thenReturn(true);
        var id = UUID.randomUUID();
        var result = mock(Result.class);
        when(result.getReviewId()).thenReturn(id);
        when(live.workHistory(11, 12, null)).thenReturn(List.of(result));
        var row = mock(ReviewItemRepository.OwnItem.class);
        when(row.getItemId()).thenReturn(41L);
        when(row.getReviewId()).thenReturn(id);
        when(row.getCreatedAt()).thenReturn(Instant.EPOCH);
        when(row.getStatus()).thenReturn("COMPLETE");
        when(items.ownItems(eq(11L), eq(12L), eq(new Long[0]), eq(new UUID[] {id}), any(), any(), eq(2)))
                .thenReturn(List.of(row));

        assertThat(service.list(11, null, 1).content())
                .singleElement()
                .satisfies(review -> assertThat(review.reviewId()).isEqualTo(id));
    }

    @Test
    void shouldKeepTheReviewReferenceWhenTheItemIsMissing() {
        var items = mock(ReviewItemRepository.class);
        var developer = mock(CurrentDeveloperLookup.class);
        var live = mock(ReviewLiveQueryService.class);
        var access = mock(StandingWorkspaceAccess.class);
        when(access.isMember(11, 12)).thenReturn(true);
        var service = new MyReviewsQueryService(items, developer, live, mock(ProductReferenceQuery.class), access);
        var row = mock(ReviewItemRepository.OwnItem.class);
        when(row.getItemId()).thenReturn(41L);
        when(row.getReviewId()).thenReturn(UUID.randomUUID());
        when(row.getCreatedAt()).thenReturn(Instant.EPOCH);
        when(row.getStatus()).thenReturn("COMPLETE");
        when(developer.currentDeveloperIdElseThrow()).thenReturn(12L);
        when(items.practicesNamingPerson(11, 12)).thenReturn(List.of(23L));
        when(live.enabled(11, List.of(23L))).thenReturn(Set.of(23L));
        when(items.ownItems(eq(11L), eq(12L), any(), any(), any(), any(), eq(2)))
                .thenReturn(List.of(row));

        var page = service.list(11, null, 1);
        assertThat(page.content()).singleElement().satisfies(review -> {
            assertThat(review.reviewId()).isEqualTo(row.getReviewId());
            assertThat(review.label()).isEqualTo("Unavailable work · 41");
        });
        assertThat(page.nextCursor()).isNull();
    }
}
