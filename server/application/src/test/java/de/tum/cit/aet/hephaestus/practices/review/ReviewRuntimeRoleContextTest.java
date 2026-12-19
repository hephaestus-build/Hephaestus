package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.core.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemEventService;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.integration.core.framework.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.integration.core.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.practices.PracticeItemOptions;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.practices.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.practices.result.ResultAdmissionPolicy;
import de.tum.cit.aet.hephaestus.practices.result.ResultCommunicationRepository;
import de.tum.cit.aet.hephaestus.practices.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.practices.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.practices.result.ResultPresentation;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.practices.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.practices.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.practices.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewFeedbackRepairs;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.practices.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceReviewRepositories;
import de.tum.cit.aet.hephaestus.workspace.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceCommands;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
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
                            OffPracticeMilestones.class,
                            ReviewOutcomeMeters.class,
                            PracticeReviewCoverageService.class,
                            WorkspaceReviewRepositories.class,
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
            WorkspaceCommands.class,
            MonitoredRepositoryQuery.class,
            MembershipReviewSelection.class,
            HistoryCustodyQuery.class,
            TeamAiReviewCheck.class,
            PracticeRepository.class,
            ResultRepository.class,
            ResultMarkRepository.class,
            ProblemRepository.class,
            EvidenceAuthorization.class,
            ResultSourceAuthorization.class,
            ProductItemRepository.class,
            RegisteredItemLabels.class,
            ItemDescriptorRegistry.class,
            AccountReferenceService.class,
            ResultCommunicationRepository.class,
            FeedbackVisibilityService.class,
            ReviewFeedbackRepairs.class,
            ReviewRepository.class,
            ReviewItemRepository.class,
            ReviewPracticeRepository.class,
            ScanReportService.class,
            PracticeVersionRepository.class,
            ProductItemQuery.class,
            ReviewFreshness.class,
            ResultFreshness.class,
            PracticeItemOptions.class,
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
            assertThat(app).hasSingleBean(WorkspaceReviewRepositories.class);
            assertThat(app).hasSingleBean(ResultAdmissionPolicy.class);
            assertThat(app).doesNotHaveBean(ReviewServiceImpl.class);
        });
    }
}
