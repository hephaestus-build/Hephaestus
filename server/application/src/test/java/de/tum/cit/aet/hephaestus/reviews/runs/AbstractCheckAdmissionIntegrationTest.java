package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReviewHold;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

public abstract class AbstractCheckAdmissionIntegrationTest extends BaseIntegrationTest {
    @BeforeEach
    void startReviews(@Autowired ReviewStarts reviewStarts) {
        when(reviewStarts.enabled()).thenReturn(true);
    }

    @MockitoSpyBean
    protected ProductItemQuery productItems;

    @MockitoSpyBean
    protected ScmItemService scmItems;

    @MockitoSpyBean
    protected ScmReviewHold reviewHold;

    @MockitoBean
    protected ReviewRuntimeQuery runtime;

    @MockitoBean
    protected ReviewModelBindings models;

    @MockitoBean
    protected ReviewBudget budget;
}
