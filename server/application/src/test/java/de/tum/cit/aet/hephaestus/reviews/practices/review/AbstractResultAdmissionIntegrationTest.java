package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.agentruns.practices.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

public abstract class AbstractResultAdmissionIntegrationTest extends BaseIntegrationTest {
    @MockitoSpyBean
    protected ProductItemQuery productItems;

    @MockitoSpyBean
    protected ScmItemService scmItems;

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
