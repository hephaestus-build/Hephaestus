package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import org.junit.jupiter.api.Test;

class ReviewItemActionsTest extends BaseUnitTest {
    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final ReviewRequestService requests = mock(ReviewRequestService.class);

    @Test
    void shouldOfferNoReviewRequestForABoard() {
        when(items.require(1, 3)).thenReturn(new ItemRef(1, 3, new ItemKind(ItemKind.CAPTURED_BOARD), 3L, null, null));

        assertThat(new ReviewItemActions(items, requests).forReader(1, 7, 3)).isEmpty();
        verifyNoInteractions(requests);
    }
}
