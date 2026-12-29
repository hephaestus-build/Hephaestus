package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompleted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.ReviewedItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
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
        new ReviewedItemListener(reviews, List.of()).onReviewCompleted(event);
        verifyNoInteractions(reviews);
    }

    @Test
    void shouldSettleAnUnavailableItemButLetADatabaseFailureRetry() {
        var item = new ItemRef(7L, 41L, new ItemKind("scm.issue"), 19L, null, null);
        var review = new ReviewSnapshot(
                event.reviewId(),
                7L,
                item,
                ReviewKind.ITEM,
                new ItemVersion("frozen", null),
                ReviewOrigin.EVENT,
                1L,
                List.of());
        when(reviews.find(7L, event.reviewId())).thenReturn(Optional.of(review));
        ReviewedItems unavailable = (ref, version) -> {
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Item unavailable");
        };
        var failure = new DataAccessResourceFailureException("Database unavailable");
        ReviewedItems offline = (ref, version) -> {
            throw failure;
        };
        var listener = new ReviewedItemListener(reviews, List.of(unavailable, offline));
        assertThatThrownBy(() -> listener.onReviewCompleted(event)).isSameAs(failure);
    }
}
