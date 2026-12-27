package de.tum.cit.aet.hephaestus.reviews.review;

import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReviewHold;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

public abstract class AbstractResultAdmissionIntegrationTest extends BaseIntegrationTest {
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
    protected ReviewAttemptGuard ownership;

    @MockitoBean
    protected ReviewRuntimeQuery runtime;

    @MockitoBean
    protected ReviewModelBindings models;

    @MockitoBean
    protected ReviewBudget budget;

    @MockitoBean
    protected HistoryCustodyQuery custody;
}
