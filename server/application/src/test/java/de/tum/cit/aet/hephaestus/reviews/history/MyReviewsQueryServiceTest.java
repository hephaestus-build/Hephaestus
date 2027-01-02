package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.ai.models.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrierRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MyReviewsQueryServiceTest extends BaseUnitTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheReferenceOfAMissingItemAndOnlyReadTheWorkOnThePage(boolean more) {
        var items = mock(ReviewRepository.class);
        var developer = mock(CurrentDeveloperLookup.class);
        var access = mock(StandingWorkspaceAccess.class);
        when(access.isMember(11, 12)).thenReturn(true);
        var work = mock(OpenableItems.class);
        var missing = mock(OpenableItems.Opening.class);
        when(work.open(11, 12, List.of(41L))).thenReturn(missing);
        when(missing.items()).thenReturn(Set.of());
        when(missing.recheck()).thenReturn(Set.of());
        var transactions = new ReviewRequestTransactions(
                mock(ConversationContextShare.class),
                mock(ItemIndexService.class),
                mock(OwnerScope.class),
                mock(MaintenanceBarrierRepository.class));
        var service = new MyReviewsQueryService(
                items, developer, transactions, work, mock(ProductReferenceQuery.class), access);
        var row = mock(ReviewRepository.OwnItem.class);
        when(row.getItemId()).thenReturn(41L);
        when(row.getReviewId()).thenReturn(UUID.randomUUID());
        when(row.getCreatedAt()).thenReturn(Instant.EPOCH);
        when(row.getStatus()).thenReturn("COMPLETE");
        when(developer.currentDeveloperIdElseThrow()).thenReturn(12L);
        var next = mock(ReviewRepository.OwnItem.class);
        when(items.ownItems(eq(11L), eq(12L), any(), any(), eq(2)))
                .thenReturn(more ? List.of(row, next) : List.of(row));

        var page = service.list(11, null, 1);
        assertThat(page.content()).singleElement().satisfies(review -> {
            assertThat(review.reviewId()).isEqualTo(row.getReviewId());
            assertThat(review.reference()).isEqualTo(ProviderReference.UNAVAILABLE);
        });
        if (more) assertThat(page.nextCursor()).isNotNull();
        else assertThat(page.nextCursor()).isNull();
        verifyNoInteractions(next);
    }
}
