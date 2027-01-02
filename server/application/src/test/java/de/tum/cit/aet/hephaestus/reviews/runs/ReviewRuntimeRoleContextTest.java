package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ReviewedMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberReviewScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckFeedback;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.NotReadLines;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.disputes.CheckMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckProofMapper;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewedMonitorsAdapter;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewRepositorySelection;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettingsRepository;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.SharedWorkAiCheck;
import de.tum.cit.aet.hephaestus.reviews.review.OwedWorkflows;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckFreshness;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.triggers.MemberReviewScopeAdapter;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import tools.jackson.databind.json.JsonMapper;

class ReviewRuntimeRoleContextTest extends BaseUnitTest {
    @ComponentScan(
            basePackages = "de.tum.cit.aet.hephaestus.reviews",
            useDefaultFilters = false,
            includeFilters =
                    @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = ReviewClosure.FollowUp.class))
    static class FollowUpConfiguration {}

    private final ApplicationContextRunner context = withMocks(
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            ReviewSnapshotQueryService.class,
                            ReviewStartService.class,
                            ReviewClosure.class,
                            FollowUpConfiguration.class,
                            OwedWorkflows.class,
                            ReviewOutcomeMeters.class,
                            PracticeReviewCoverageService.class,
                            MemberReviewScopeAdapter.class,
                            ReviewedMonitorsAdapter.class,
                            ReviewRepositorySelection.class,
                            ProductReferenceQuery.class)
                    .withBean(EntityManagerFactory.class, () -> mock(EntityManagerFactory.class))
                    .withBean(Clock.class, Clock::systemUTC)
                    .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                    .withBean(JsonMapper.class, () -> JsonMapper.builder().build()),
            WorkspaceQueries.class,
            ReviewScopeRepositoryRepository.class,
            ActiveConnections.class,
            MonitoredRepositoryQuery.class,
            RepositoryMonitors.class,
            MembershipReviewSelection.class,
            ReviewSettingsRepository.class,
            SharedWorkAiCheck.class,
            CheckRepository.class,
            CheckMarkRepository.class,
            ProblemRepository.class,
            ProblemRecords.class,
            FindingRepository.class,
            EvidenceRepository.class,
            CheckProofMapper.class,
            EvidenceAuthorization.class,
            CheckSourceAuthorization.class,
            WorkItems.class,
            WorkReads.class,
            WorkspaceMemberships.class,
            RegisteredItemLabels.class,
            ItemDescriptorRegistry.class,
            IntegrationManifestRegistry.class,
            AccountReferenceService.class,
            CheckCommunicationRepository.class,
            OwnerScope.class,
            CheckFeedback.class,
            NotReadLines.class,
            ReviewEnded.class,
            ReviewRepository.class,
            ReviewItemRepository.class,
            ReviewPracticeRepository.class,
            ProductItemQuery.class,
            ReviewFreshness.class,
            ReviewEngines.class,
            CheckFreshness.class,
            ReviewOccasions.class,
            CriterionChecks.class,
            ReviewWorkflows.class,
            WorkflowsInUse.class,
            SavedTrialInputs.class,
            ItemEventService.class,
            ItemIndexService.class);

    // One withBean call per statement: NullAway infers a generic call chain through every receiver, so a long
    // chain of generic calls with lambdas grows its inference work exponentially.
    private static ApplicationContextRunner withMocks(ApplicationContextRunner runner, Class<?>... types) {
        var withMocks = runner;
        for (Class<?> type : types) {
            withMocks = withMock(withMocks, type);
        }
        return withMocks;
    }

    private static <T> ApplicationContextRunner withMock(ApplicationContextRunner runner, Class<T> type) {
        return runner.withBean(type, () -> mock(type));
    }

    @Test
    void shouldSupplyFrozenReadsAndTheCommandServiceOnTheServer() {
        context.withPropertyValues("hephaestus.runtime.server.enabled=true").run(app -> {
            assertThat(app).hasSingleBean(ReviewSnapshotQuery.class);
            assertThat(app).hasSingleBean(ReviewStart.class);
            assertThat(app).hasSingleBean(ReviewClosure.class);
            assertThat(app).hasSingleBean(ReviewClosure.FollowUp.class);
            assertThat(app).hasSingleBean(ReviewOutcomeMeters.class);
            assertThat(app).hasSingleBean(ProductReferenceQuery.class);
            assertThat(app).hasSingleBean(PracticeReviewCoverageService.class);
            assertThat(app).hasSingleBean(ReviewedMonitors.class);
            assertThat(app).hasSingleBean(MemberReviewScope.class);
            assertThat(app).doesNotHaveBean(ReviewServiceImpl.class);
        });
    }
}
