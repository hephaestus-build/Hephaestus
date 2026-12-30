package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.result.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.result.NotReadLines;
import de.tum.cit.aet.hephaestus.reviews.result.ResultAdmissionPolicy;
import de.tum.cit.aet.hephaestus.reviews.result.ResultCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFeedback;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultPresentation;
import de.tum.cit.aet.hephaestus.reviews.result.ResultProofMapper;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.SharedWorkAiCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.RepositoryMonitorReplacement;
import de.tum.cit.aet.hephaestus.work.contract.ReviewedMonitors;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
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
                            ReviewReaderOutcomes.class,
                            ReviewFollowUp.class,
                            OffPracticeMilestones.class,
                            OwedPractices.class,
                            ReviewOutcomeMeters.class,
                            PracticeReviewCoverageService.class,
                            MemberReviewScopeAdapter.class,
                            ReviewedMonitorsAdapter.class,
                            ReviewRepositorySelection.class,
                            ResultAdmissionPolicy.class,
                            ResultViewQuery.class,
                            ResultPresentation.class,
                            ResultVisibilityPolicy.class,
                            ProductReferenceQuery.class)
                    .withBean(EntityManagerFactory.class, () -> mock(EntityManagerFactory.class))
                    .withBean(Clock.class, Clock::systemUTC)
                    .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                    .withBean(JsonMapper.class, () -> JsonMapper.builder().build()),
            WorkspaceQueries.class,
            ReviewScopeRepositoryRepository.class,
            ActiveConnections.class,
            MonitoredRepositoryQuery.class,
            RepositoryMonitorCommands.class,
            RepositoryMonitorQuery.class,
            MembershipReviewSelection.class,
            ReviewSettingsRepository.class,
            HistoryCustodyQuery.class,
            SharedWorkAiCheck.class,
            ReviewPracticeQueries.class,
            ResultRepository.class,
            ResultMarkRepository.class,
            ProblemRepository.class,
            ProblemRecords.class,
            SightingRepository.class,
            EvidenceRepository.class,
            ResultProofMapper.class,
            EvidenceAuthorization.class,
            ResultSourceAuthorization.class,
            WorkItems.class,
            ReviewMemberRepository.class,
            RegisteredItemLabels.class,
            ItemDescriptorRegistry.class,
            AccountReferenceService.class,
            ResultCommunicationRepository.class,
            ResultFeedback.class,
            NotReadLines.class,
            ReviewEnded.class,
            ReviewRepository.class,
            ReviewJobRepository.class,
            ReviewItemRepository.class,
            ReviewPracticeRepository.class,
            PracticeVersionRepository.class,
            ProductItemQuery.class,
            ReviewFreshness.class,
            ReviewEngines.class,
            ResultFreshness.class,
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
            assertThat(app).hasSingleBean(ResultViewQuery.class);
            assertThat(app).hasSingleBean(ResultPresentation.class);
            assertThat(app).hasSingleBean(ResultVisibilityPolicy.class);
            assertThat(app).hasSingleBean(ProductReferenceQuery.class);
            assertThat(app).hasSingleBean(PracticeReviewCoverageService.class);
            assertThat(app).hasSingleBean(ReviewedMonitors.class);
            assertThat(app).hasSingleBean(MemberReviewScope.class);
            assertThat(app).hasSingleBean(RepositoryMonitorReplacement.class);
            assertThat(app).hasSingleBean(ResultAdmissionPolicy.class);
            assertThat(app).doesNotHaveBean(ReviewServiceImpl.class);
        });
    }
}
