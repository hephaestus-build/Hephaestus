package de.tum.cit.aet.hephaestus.reviews.triggers;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewedItems;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompleted;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class ReviewedItemListenerTest extends BaseUnitTest {
    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final ReviewCompleted event = new ReviewCompleted(UUID.randomUUID(), 7L);

    @Test
    void shouldSkipTheLookupWithoutASource() {
        new ReviewedItemListener(reviews, List.of(), mock(OwnerScope.class)).onReviewCompleted(event);
        verifyNoInteractions(reviews);
    }

    @Test
    void shouldSettleAnUnavailableItemButLetADatabaseFailureRetry() {
        var item = new ItemRef(7L, 41L, new ItemKind("github.issue"), null);
        var review = new ReviewSnapshot(
                event.reviewId(),
                7L,
                item,
                ReviewKind.ITEM,
                new ItemVersion("frozen", null),
                ReviewOrigin.EVENT,
                1L,
                null);
        when(reviews.find(7L, event.reviewId())).thenReturn(Optional.of(review));
        ReviewedItems unavailable = (ref, version) -> {
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Item unavailable");
        };
        var failure = new DataAccessResourceFailureException("Database unavailable");
        ReviewedItems offline = (ref, version) -> {
            throw failure;
        };
        var listener = new ReviewedItemListener(reviews, List.of(unavailable, offline), mock(OwnerScope.class));
        assertThatThrownBy(() -> listener.onReviewCompleted(event)).isSameAs(failure);
    }
}
