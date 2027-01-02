package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MyReviewsQueryServiceTest extends BaseUnitTest {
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
        when(items.ownItems(eq(11L), eq(12L), any(), any(), any(), eq(2))).thenReturn(List.of(row));

        var page = service.list(11, null, 1);
        assertThat(page.content()).singleElement().satisfies(review -> {
            assertThat(review.reviewId()).isEqualTo(row.getReviewId());
            assertThat(review.reference()).isEqualTo(ProviderReference.UNAVAILABLE);
        });
        assertThat(page.nextCursor()).isNull();
    }
}
