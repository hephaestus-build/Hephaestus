package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeReviewVolumeQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.review.PracticeReviewPreconditionRequiredException;
import de.tum.cit.aet.hephaestus.workspaces.review.PracticeReviewScopeSummaryDTO;
import de.tum.cit.aet.hephaestus.workspaces.review.PracticeReviewSettingsDTO;
import de.tum.cit.aet.hephaestus.workspaces.review.StalePracticeReviewSettingsException;
import de.tum.cit.aet.hephaestus.workspaces.review.UpdatePracticeReviewSettingsRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.review.dto.WorkspaceReviewScopeDTO;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeDeliveryStatus;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeReviewField;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;

class PracticeReviewSettingsServiceTest extends BaseUnitTest {

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private ConfigAuditPort configAudit;

    @Mock
    private PracticeReviewCoverageService coverageService;

    @Mock
    private PracticeReviewVolumeQuery volumeQuery;

    private PracticeReviewSettingsService service;
    private Workspace workspace;
    private WorkspaceContext context;

    private final PracticeReviewProperties reviewProperties =
            new PracticeReviewProperties(false, 15, 5, null, 12, 16000, 342_000, Duration.ofMinutes(10));

    @BeforeEach
    void setUp() {
        service = new PracticeReviewSettingsService(
                WorkspacePortFixtures.queries(workspaceRepository),
                WorkspacePortFixtures.commands(workspaceRepository),
                reviewProperties,
                configAudit,
                coverageService,
                volumeQuery);
        lenient().when(coverageService.replace(any(), any())).thenAnswer(invocation -> {
            WorkspaceQueries.ReviewWorkspace state = invocation.getArgument(0);
            WorkspaceReviewScope scope = invocation.getArgument(1);
            return state.withReviewSettings(
                    state.reviewSettings().applyRollout(scope.repositoryMode(), scope.personMode(), null));
        });
        workspace = new Workspace();
        workspace.setId(1L);
        workspace.setWorkspaceSlug("ws");
        context = new WorkspaceContext(1L, "ws", "Ws", AccountType.ORG, null, Set.of());
        lenient().when(coverageService.scope(any())).thenReturn(WorkspaceReviewScope.ALL);
        lenient().when(coverageService.wireScope(any())).thenReturn(wire(WorkspaceReviewScope.ALL));
        lenient().when(coverageService.fromWire(ArgumentMatchers.eq(1L), any())).thenAnswer(i -> {
            WorkspaceReviewScopeDTO dto = i.getArgument(1);
            return new WorkspaceReviewScope(
                    dto.repositories(),
                    dto.people(),
                    List.of(),
                    dto.accountIds().stream().map(Long::parseLong).toList());
        });
        lenient()
                .when(coverageService.summary(any(), ArgumentMatchers.eq(0)))
                .thenReturn(new PracticeReviewScopeSummaryDTO(0, 0, 0, 0, 0, 30));
    }

    @Test
    void getSettingsReturnsEffectiveValuesAndRevisionEtag() {
        readsWorkspace();

        PracticeReviewSettingsDTO view = service.getSettings(context);

        assertThat(view.cooldownMinutes()).isEqualTo(15);
        assertThat(view.cooldownMinutesOverride()).isNull();
        assertThat(view.etag()).isEqualTo("\"0\"");
        assertThat(view.revision()).isEqualTo("0");
    }

    @Test
    void updateRequiresIfMatch() {
        writesWorkspace();

        assertThatThrownBy(() -> service.updatePracticeReview(context, patch(true, 30), null))
                .isInstanceOf(PracticeReviewPreconditionRequiredException.class);
    }

    @Test
    void staleEtagCannotOverwriteAConcurrentChange() {
        writesWorkspace();
        workspace.getReviewSettings().incrementConfigVersion();

        assertThatThrownBy(() -> service.updatePracticeReview(context, patch(true, 30), tag(0)))
                .isInstanceOf(StalePracticeReviewSettingsException.class);
        assertThat(workspace.getReviewSettings().getDeliverToMerged()).isNull();
    }

    @Test
    void updateAppliesPatchAndAudits() {
        writesWorkspace();

        PracticeReviewSettingsDTO view = service.updatePracticeReview(context, patch(true, 30), tag(0));

        assertThat(workspace.getReviewSettings().getDeliverToMerged()).isTrue();
        assertThat(workspace.getReviewSettings().getCooldownMinutes()).isEqualTo(30);
        assertThat(view.revision()).as("only a pause of sending raises it").isEqualTo("0");
        assertThat(view.etag()).isEqualTo("\"1\"");
        verify(configAudit).record(any());
    }

    @Test
    void noOpUpdateChangesEtagWithoutInvalidatingAdmittedJobs() {
        writesWorkspace();

        PracticeReviewSettingsDTO view = service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(null, null, null, null, null, null, null, null),
                tag(0));

        assertThat(view.revision()).isEqualTo("0");
        assertThat(view.etag()).isEqualTo("\"1\"");
    }

    @Test
    void setsOnRequestAsTheWorkspaceDefaultAndResetsItToInherit() {
        writesWorkspace();

        var set = service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, null, null, FeedbackMode.ON_REQUEST, null, null, null),
                tag(0));
        assertThat(workspace.getReviewSettings().getDefaultFeedbackMode()).isEqualTo("ON_REQUEST");

        service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, null, null, null, Set.of(PracticeReviewField.DEFAULT_FEEDBACK_MODE), null, null),
                EntityTagPrecondition.parse(set.etag()));
        assertThat(workspace.getReviewSettings().getDefaultFeedbackMode()).isNull();
    }

    @Test
    void cooldownUpdateDoesNotInvalidateAdmittedJobs() {
        writesWorkspace();

        PracticeReviewSettingsDTO view = service.updatePracticeReview(context, patch(null, 30), tag(0));

        assertThat(view.revision()).isEqualTo("0");
        assertThat(view.etag()).isEqualTo("\"1\"");
    }

    @Test
    void coverageIsReplacedWholesaleAndItsModesBecomeCurrent() {
        writesWorkspace();
        WorkspaceReviewScope selectedEmpty =
                new WorkspaceReviewScope(ReviewScopeMode.SELECTED, ReviewScopeMode.SELECTED, List.of(), List.of());
        when(coverageService.scope(any())).thenReturn(WorkspaceReviewScope.ALL, selectedEmpty);
        when(coverageService.wireScope(any())).thenReturn(wire(selectedEmpty));

        PracticeReviewSettingsDTO view = service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, wire(selectedEmpty), null, null, null, null, null),
                tag(0));

        verify(coverageService).replace(any(), ArgumentMatchers.eq(selectedEmpty));
        assertThat(view.reviewScope()).isEqualTo(wire(selectedEmpty));
    }

    @Test
    void onlyPausingSendingHoldsTheFeedbackOfEarlierReviews() {
        writesWorkspace();

        service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, null, PracticeDeliveryStatus.PAUSED, null, null, null, null),
                tag(0));
        assertThat(workspace.getReviewSettings().getRolloutRevision()).isOne();
        service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, null, PracticeDeliveryStatus.ACTIVE, null, null, null, null),
                tag(1));

        assertThat(workspace.getReviewSettings().getDeliveryStatus()).isEqualTo(PracticeDeliveryStatus.ACTIVE);
        assertThat(workspace.getReviewSettings().getRolloutRevision()).isOne();
    }

    @Test
    void changingTheReviewScopeEndsNothingByItself() {
        writesWorkspace();
        WorkspaceReviewScope selectedEmpty =
                new WorkspaceReviewScope(ReviewScopeMode.SELECTED, ReviewScopeMode.SELECTED, List.of(), List.of());
        when(coverageService.scope(any()))
                .thenReturn(WorkspaceReviewScope.ALL, selectedEmpty, selectedEmpty, WorkspaceReviewScope.ALL);

        service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, wire(selectedEmpty), null, null, null, null, null),
                tag(0));
        service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, wire(WorkspaceReviewScope.ALL), null, null, null, null, null),
                tag(1));

        assertThat(workspace.getReviewSettings().getRolloutRevision()).isZero();
    }

    @Test
    void changingTheDefaultFeedbackModeEndsNothingByItself() {
        writesWorkspace();

        service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, null, null, FeedbackMode.AUTOMATIC, null, null, null),
                tag(0));

        assertThat(workspace.getReviewSettings().getRolloutRevision()).isZero();
    }

    @Test
    void changingGeneratedPathsEndsNothing() {
        writesWorkspace();
        when(coverageService.generatedPaths(any())).thenReturn(Map.of()).thenReturn(Map.of("2", List.of("dist/**")));

        service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, null, null, null, null, Map.of("2", List.of("dist/**")), null),
                tag(0));

        assertThat(workspace.getReviewSettings().getRolloutRevision()).isZero();
    }

    @Test
    void turnsTheWorkCopyBackOnAndStoresTheDefaultModeThatAnUnsetDefaultAlreadyResolvedTo() {
        writesWorkspace();
        assertThat(workspace.getReviewSettings().getDefaultFeedbackMode()).isNull();
        assertThat(workspace.getReviewSettings().isWorkCopyEnabled()).isFalse();

        var view = service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(null, null, null, null, null, null, null, true),
                tag(0));

        assertThat(workspace.getReviewSettings().isWorkCopyEnabled()).isTrue();
        assertThat(workspace.getReviewSettings().getDefaultFeedbackMode()).isEqualTo("AUTOMATIC");
        assertThat(view.workCopyEnabled()).isTrue();
        assertThat(workspace.getReviewSettings().getRolloutRevision()).isZero();
    }

    @Test
    void turnsTheWorkCopyOffWithoutChangingTheDefaultMode() {
        writesWorkspace();
        workspace.getReviewSettings().setDefaultFeedbackMode("AUTOMATIC");
        workspace.getReviewSettings().setWorkCopyEnabled(true);

        var view = service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(null, null, null, null, null, null, null, false),
                tag(0));

        assertThat(workspace.getReviewSettings().isWorkCopyEnabled()).isFalse();
        assertThat(workspace.getReviewSettings().getDefaultFeedbackMode()).isEqualTo("AUTOMATIC");
        assertThat(view.workCopyEnabled()).isFalse();
    }

    @Test
    void aFreshWorkspaceStoresNoDefaultModeAndTheSwitchOff() {
        assertThat(new Workspace().getReviewSettings().getDefaultFeedbackMode()).isNull();
        assertThat(new Workspace().getReviewSettings().isWorkCopyEnabled()).isFalse();
    }

    @Test
    void resettingTheDefaultModeStoresAndShowsTheSwitchOff() {
        writesWorkspace();
        workspace.getReviewSettings().setDefaultFeedbackMode("AUTOMATIC");
        workspace.getReviewSettings().setWorkCopyEnabled(true);

        var view = service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, null, null, null, Set.of(PracticeReviewField.DEFAULT_FEEDBACK_MODE), null, null),
                tag(0));

        assertThat(workspace.getReviewSettings().getDefaultFeedbackMode()).isNull();
        assertThat(workspace.getReviewSettings().isWorkCopyEnabled()).isFalse();
        assertThat(view.workCopyEnabled()).isFalse();
    }

    @Test
    void choosingAModeAfterAResetKeepsTheSwitchOff() {
        writesWorkspace();
        workspace.getReviewSettings().setDefaultFeedbackMode("AUTOMATIC");
        workspace.getReviewSettings().setWorkCopyEnabled(true);
        var reset = service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, null, null, null, Set.of(PracticeReviewField.DEFAULT_FEEDBACK_MODE), null, null),
                tag(0));

        var view = service.updatePracticeReview(
                context,
                new UpdatePracticeReviewSettingsRequestDTO(
                        null, null, null, null, FeedbackMode.AUTOMATIC, null, null, null),
                EntityTagPrecondition.parse(reset.etag()));

        assertThat(workspace.getReviewSettings().getDefaultFeedbackMode()).isEqualTo("AUTOMATIC");
        assertThat(workspace.getReviewSettings().isWorkCopyEnabled()).isFalse();
        assertThat(view.workCopyEnabled()).isFalse();
    }

    @Test
    void refusesApproveFirstAsTheDefaultMode() {
        assertThatThrownBy(() -> service.updatePracticeReview(
                        context,
                        new UpdatePracticeReviewSettingsRequestDTO(
                                null, null, null, null, FeedbackMode.APPROVE_FIRST, null, null, null),
                        tag(0)))
                .isInstanceOf(InvalidInputException.class);
    }

    private static WorkspaceReviewScopeDTO wire(WorkspaceReviewScope scope) {
        return new WorkspaceReviewScopeDTO(
                scope.repositoryMode(),
                scope.personMode(),
                List.of(),
                scope.accountIds().stream().map(Object::toString).toList());
    }

    private void readsWorkspace() {
        when(workspaceRepository.findById(1L)).thenReturn(Optional.of(workspace));
    }

    private void writesWorkspace() {
        when(workspaceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(workspace));
        lenient().when(workspaceRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static UpdatePracticeReviewSettingsRequestDTO patch(
            @Nullable Boolean deliverToMerged, @Nullable Integer cooldownMinutes) {
        return new UpdatePracticeReviewSettingsRequestDTO(
                deliverToMerged, cooldownMinutes, null, null, null, null, null, null);
    }

    private static EntityTagPrecondition tag(long revision) {
        return EntityTagPrecondition.parse("\"" + revision + "\"");
    }
}
