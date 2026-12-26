package de.tum.cit.aet.hephaestus.practices.practice.feedbackmode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.mentor.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.practices.practice.GroupAttributes;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupService;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeService;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class FeedbackModeReviewIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ResultStore resultStore;

    @Autowired
    ResultRepository results;

    @MockitoBean
    ReviewAttemptGuard ownership;

    @MockitoBean
    ReviewRuntimeQuery runtime;

    @MockitoBean
    ReviewModelBindings models;

    @MockitoBean
    ReviewBudget budget;

    @MockitoBean
    HistoryCustodyQuery custody;

    @Autowired
    CatalogOriginPresenter presenter;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticeRepository practices;

    @Autowired
    PracticeService service;

    @Autowired
    PracticeGroupService groups;

    @Autowired
    FeedbackModeRollupService rollups;

    @Test
    void shouldKeepReviewEligibilityWhenFeedbackIsOff() {
        var owner = persistUser("mode-owner");
        var workspace = createWorkspace("mode-off", "Modes", "mode-org", AccountType.ORG, owner);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "off-review",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
        practice.setFeedbackMode(FeedbackMode.OFF);
        practices.saveAndFlush(practice);
        assertThat(service.listReviewedPractices(WorkspaceContext.fromWorkspace(workspace, Set.of(), null)))
                .extracting(Practice::getId)
                .contains(practice.getId());
    }

    @Test
    void shouldListAPracticeAsReviewedOnlyWhileItIsNotStopped() {
        var owner = persistUser("stopped-owner");
        var workspace = createWorkspace("stopped-list", "Stopped", "stopped-org", AccountType.ORG, owner);
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "stopped-review",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));

        service.setState(ctx, practice.getSlug(), PracticeState.STOPPED);
        assertThat(service.listReviewedPractices(ctx))
                .extracting(Practice::getId)
                .doesNotContain(practice.getId());

        service.setState(ctx, practice.getSlug(), PracticeState.ACTIVE);
        assertThat(service.listReviewedPractices(ctx))
                .extracting(Practice::getId)
                .contains(practice.getId());
    }

    @Test
    void shouldApplyAndClearEveryModeOverrideWithoutChangingThePracticeVersion() {
        var owner = persistUser("mode-owner");
        var workspace = createWorkspace("mode-inherit", "Modes", "mode-inherit-org", AccountType.ORG, owner);
        PracticeSettingsFixtures.defaultMode(workspace.getId(), "AUTOMATIC");
        ReviewSettingsFixtures.row(PostgreSQLTestContainer.ownerJdbc(), workspace.getId());
        FeedbackSettingsFixtures.pauses(workspace.getId(), 0);
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var group = groups.createGroup(ctx, "mode-group", new GroupAttributes("Modes", null, null, null, null), true);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "inherited-review",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                group.getId(),
                0,
                null));
        var versionId = practice.getCurrentVersion().getId();
        assertThat(FeedbackModeResolver.resolvePractice(practice, FeedbackMode.AUTOMATIC)
                        .mode())
                .isEqualTo(FeedbackMode.AUTOMATIC);
        groups.setFeedbackMode(ctx, group.getSlug(), FeedbackMode.OFF, null);
        var reloaded = service.getPractice(ctx, practice.getSlug());
        assertThat(FeedbackModeResolver.resolvePractice(reloaded, FeedbackMode.AUTOMATIC)
                        .mode())
                .isEqualTo(FeedbackMode.OFF);
        service.setFeedbackMode(ctx, practice.getSlug(), FeedbackMode.ON_REQUEST, null);
        reloaded = service.getPractice(ctx, practice.getSlug());
        assertThat(FeedbackModeResolver.resolvePractice(reloaded, FeedbackMode.AUTOMATIC)
                        .mode())
                .isEqualTo(FeedbackMode.ON_REQUEST);
        service.setFeedbackMode(ctx, practice.getSlug(), null, null);
        groups.setFeedbackMode(ctx, group.getSlug(), null, null);
        reloaded = service.getPractice(ctx, practice.getSlug());
        assertThat(FeedbackModeResolver.resolvePractice(reloaded, FeedbackMode.AUTOMATIC)
                        .mode())
                .isEqualTo(FeedbackMode.AUTOMATIC);
        assertThat(reloaded.getCurrentVersion().getId()).isEqualTo(versionId);
        assertThat(presenter.history(reloaded)).hasSize(1);
    }

    @Test
    void shouldSetOnRequestOnAPracticeAndItsGroupCountItAndReturnToTheInheritedMode() {
        var owner = persistUser("mode-owner");
        var workspace = createWorkspace("mode-on-request", "Modes", "mode-on-request-org", AccountType.ORG, owner);
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var group = groups.createGroup(ctx, "asked", new GroupAttributes("Asked", null, null, null, null), true);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "asked-review",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                group.getId(),
                0,
                null));

        service.setFeedbackMode(ctx, practice.getSlug(), FeedbackMode.ON_REQUEST, null);
        assertThat(practices.findById(practice.getId()).orElseThrow().getFeedbackMode())
                .isEqualTo(FeedbackMode.ON_REQUEST);
        assertThat(rollups.rollup(workspace.getId()).onRequest()).isEqualTo(1);

        // The group's On request reaches the practice once the practice stops setting its own mode.
        groups.setFeedbackMode(ctx, group.getSlug(), FeedbackMode.ON_REQUEST, null);
        service.setFeedbackMode(ctx, practice.getSlug(), null, null);
        assertThat(FeedbackModeResolver.resolvePractice(
                                service.getPractice(ctx, practice.getSlug()), FeedbackMode.AUTOMATIC)
                        .mode())
                .isEqualTo(FeedbackMode.ON_REQUEST);

        groups.setFeedbackMode(ctx, group.getSlug(), null, null);
        assertThat(FeedbackModeResolver.resolvePractice(
                                service.getPractice(ctx, practice.getSlug()), FeedbackMode.AUTOMATIC)
                        .mode())
                .isEqualTo(FeedbackMode.AUTOMATIC);
        assertThat(rollups.rollup(workspace.getId()).onRequest()).isZero();
    }

    @Test
    void shouldPersistAnAdmittedResultWhenFeedbackModeIsOff() {
        var scenario = data.scenario();
        var ctx = WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(), null);
        service.setFeedbackMode(ctx, scenario.practice().getSlug(), FeedbackMode.OFF, null);
        var pending =
                admissions.pending(scenario, Instant.now(), scenario.account().getId());
        var workspaceId = scenario.workspace().getId();
        when(runtime.runtime(workspaceId, pending.review().getId()))
                .thenReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        pending.jobId(),
                        ReviewJobStatus.RUNNING,
                        1,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        null,
                        "mode-test")))));
        when(custody.find(workspaceId, List.of(pending.jobId())))
                .thenReturn(new HistoryCustody(true, false, List.of(), List.of(), List.of(pending.jobId())));
        var receipt = resultStore.admit(
                workspaceId,
                pending.review().getId(),
                pending.jobId(),
                1,
                List.of(admissions.candidate(pending, ResultOutcome.NOT_MET)));
        assertThat(receipt.withheldItems()).isEmpty();
        var recorded = results.findByIdAndWorkspaceId(receipt.resultIds().getFirst(), workspaceId)
                .orElseThrow();
        assertThat(recorded.getPracticeId()).isEqualTo(scenario.practice().getId());
        assertThat(recorded.getOutcome()).isEqualTo(ResultOutcome.NOT_MET);
        assertThat(service.getPractice(ctx, scenario.practice().getSlug()).getFeedbackMode())
                .isEqualTo(FeedbackMode.OFF);
    }
}
