package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.reviews.check.CheckCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.check.CheckFeedback;
import de.tum.cit.aet.hephaestus.reviews.check.CheckFreshness;
import de.tum.cit.aet.hephaestus.reviews.check.CheckMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.check.CheckPresentation;
import de.tum.cit.aet.hephaestus.reviews.check.CheckProofMapper;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.check.CheckSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.check.CheckViewQuery;
import de.tum.cit.aet.hephaestus.reviews.check.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.check.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.check.NotReadLines;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.SharedWorkAiCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.ReviewedMonitors;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberReviewScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;

class ReviewRuntimeRoleContextTest extends BaseUnitTest {
    private final ApplicationContextRunner context = withMocks(
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            ReviewSnapshotQueryService.class,
                            ReviewStartService.class,
                            ReviewClosure.class,
                            ReviewFollowUp.class,
                            OffPracticeMilestones.class,
                            OwedPractices.class,
                            ReviewOutcomeMeters.class,
                            PracticeReviewCoverageService.class,
                            MemberReviewScopeAdapter.class,
                            ReviewedMonitorsAdapter.class,
                            ReviewRepositorySelection.class,
                            CheckViewQuery.class,
                            CheckPresentation.class,
                            CheckVisibilityPolicy.class,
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
            ReviewPracticeQueries.class,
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
            ReviewMemberRepository.class,
            RegisteredItemLabels.class,
            ItemDescriptorRegistry.class,
            AccountReferenceService.class,
            CheckCommunicationRepository.class,
            OwnerScope.class,
            CheckFeedback.class,
            NotReadLines.class,
            ReviewEnded.class,
            ReviewRepository.class,
            ReviewItemRepository.class,
            ReviewPracticeRepository.class,
            PracticeVersionRepository.class,
            ProductItemQuery.class,
            ReviewFreshness.class,
            ReviewEngines.class,
            CheckFreshness.class,
            ReviewOccasions.class,
            SavedTrialInputs.class,
            ItemEventService.class,
            ItemIndexService.class,
            FeedbackModeQuery.class);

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
            assertThat(app).hasSingleBean(OffPracticeMilestones.class);
            assertThat(app).hasSingleBean(ReviewOutcomeMeters.class);
            assertThat(app).hasSingleBean(CheckViewQuery.class);
            assertThat(app).hasSingleBean(CheckPresentation.class);
            assertThat(app).hasSingleBean(CheckVisibilityPolicy.class);
            assertThat(app).hasSingleBean(ProductReferenceQuery.class);
            assertThat(app).hasSingleBean(PracticeReviewCoverageService.class);
            assertThat(app).hasSingleBean(ReviewedMonitors.class);
            assertThat(app).hasSingleBean(MemberReviewScope.class);
            assertThat(app).doesNotHaveBean(ReviewServiceImpl.class);
        });
    }
}
