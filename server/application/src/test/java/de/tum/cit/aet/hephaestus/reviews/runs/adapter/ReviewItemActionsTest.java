package de.tum.cit.aet.hephaestus.reviews.runs.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRequestService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class ReviewItemActionsTest extends BaseUnitTest {
    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final ReviewRequestService requests = mock(ReviewRequestService.class);

    @Test
    void shouldOfferNoReviewRequestForABoard() {
        when(items.require(1, 3)).thenReturn(new ItemRef(1, 3, new ItemKind(ItemKind.CAPTURED_BOARD), null));

        assertThat(new ReviewItemActions(items, requests).forReader(1, 7, 3)).isEmpty();
        verifyNoInteractions(requests);
    }
}
