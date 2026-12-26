package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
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
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Duration;
import java.util.List;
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
    private AuditLog configAudit;

    @Mock
    private PracticeReviewCoverageService coverageService;

    @Mock
    private PracticeReviewVolumeQuery volumeQuery;

    private PracticeReviewSettingsService service;
    private Workspace workspace;
    private WorkspaceContext context;

    private final PracticeReviewProperties reviewProperties =
            new PracticeReviewProperties(15, 5, null, 12, 16000, 342_000, Duration.ofMinutes(10));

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
                    state.reviewSettings().applyRollout(scope.repositoryMode(), scope.personMode()));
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
    }

    @Test
    void updateRequiresIfMatch() {
        writesWorkspace();

        assertThatThrownBy(() -> service.updatePracticeReview(context, patch(30), null))
                .isInstanceOf(PracticeReviewPreconditionRequiredException.class);
    }

    @Test
    void staleEtagCannotOverwriteAConcurrentChange() {
        writesWorkspace();
        workspace.getReviewSettings().incrementConfigVersion();

        assertThatThrownBy(() -> service.updatePracticeReview(context, patch(30), tag(0)))
                .isInstanceOf(StalePracticeReviewSettingsException.class);
        assertThat(workspace.getReviewSettings().getCooldownMinutes()).isNull();
    }

    @Test
    void updateAppliesPatchAndAudits() {
        writesWorkspace();

        PracticeReviewSettingsDTO view = service.updatePracticeReview(context, patch(30), tag(0));

        assertThat(workspace.getReviewSettings().getCooldownMinutes()).isEqualTo(30);
        assertThat(view.etag()).isEqualTo("\"1\"");
        verify(configAudit).record(any());
    }

    @Test
    void noOpUpdateChangesEtag() {
        writesWorkspace();

        PracticeReviewSettingsDTO view = service.updatePracticeReview(
                context, new UpdatePracticeReviewSettingsRequestDTO(null, null, null, null), tag(0));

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
                context, new UpdatePracticeReviewSettingsRequestDTO(null, wire(selectedEmpty), null, null), tag(0));

        verify(coverageService).replace(any(), ArgumentMatchers.eq(selectedEmpty));
        assertThat(view.reviewScope()).isEqualTo(wire(selectedEmpty));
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

    private static UpdatePracticeReviewSettingsRequestDTO patch(@Nullable Integer cooldownMinutes) {
        return new UpdatePracticeReviewSettingsRequestDTO(cooldownMinutes, null, null, null);
    }

    private static EntityTagPrecondition tag(long revision) {
        return EntityTagPrecondition.parse("\"" + revision + "\"");
    }
}
