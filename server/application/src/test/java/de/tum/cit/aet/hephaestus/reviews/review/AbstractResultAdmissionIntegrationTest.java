package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReviewHold;

public abstract class AbstractResultAdmissionIntegrationTest extends BaseIntegrationTest {
    @OwnSpy
    protected ProductItemQuery productItems;

    @OwnSpy
    protected ScmItemService scmItems;

    @OwnSpy
    protected ScmReviewHold reviewHold;

    @OwnMock
    protected ReviewAttemptGuard ownership;

    @OwnMock
    protected ReviewRuntimeQuery runtime;

    @OwnMock
    protected ReviewModelBindings models;

    @OwnMock
    protected ReviewBudget budget;

    @OwnMock
    protected HistoryCustodyQuery custody;
}
