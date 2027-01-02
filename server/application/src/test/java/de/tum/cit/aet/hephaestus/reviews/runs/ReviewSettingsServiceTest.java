package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionRequiredException;
import de.tum.cit.aet.hephaestus.reviews.requests.PracticeReviewScopeSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettings;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettingsDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettingsRepository;
import de.tum.cit.aet.hephaestus.reviews.requests.UpdateReviewSettingsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScopeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.PracticeReviewVolumeQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;

class ReviewSettingsServiceTest extends BaseUnitTest {

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private AuditLog configAudit;

    @Mock
    private PracticeReviewCoverageService coverageService;

    @Mock
    private PracticeReviewVolumeQuery volumeQuery;

    private ReviewSettingsService service;
    private Workspace workspace;
    private WorkspaceContext context;

    @Mock
    ReviewSettingsRepository settings;

    @Mock
    OwnerScope owners;

    private final ReviewSettings current = new ReviewSettings(1L);

    @BeforeEach
    void setUp() {
        service = new ReviewSettingsService(
                WorkspacePortFixtures.queries(workspaceRepository),
                settings,
                owners,
                configAudit,
                coverageService,
                volumeQuery,
                ReviewSwitchFixtures.on());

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

        ReviewSettingsDTO view = service.getSettings(context);

        assertThat(view.etag()).isEqualTo("\"0\"");
    }

    @Test
    void updateRequiresIfMatch() {

        assertThatThrownBy(() -> service.update(context, new UpdateReviewSettingsRequestDTO(null, null), null))
                .isInstanceOf(PreconditionRequiredException.class);
    }

    @Test
    void staleEtagCannotOverwriteAConcurrentChange() {
        writesWorkspace();
        current.recordChange(WorkspaceReviewScope.ALL);

        assertThatThrownBy(() -> service.update(context, new UpdateReviewSettingsRequestDTO(null, null), tag(0)))
                .isInstanceOf(PreconditionFailedException.class);
        assertThat(current.getVersion()).isOne();
    }

    @Test
    void noOpUpdateChangesEtag() {
        writesWorkspace();

        ReviewSettingsDTO view = service.update(context, new UpdateReviewSettingsRequestDTO(null, null), tag(0));

        assertThat(view.etag()).isEqualTo("\"1\"");
    }

    @Test
    void coverageIsReplacedWholesaleAndItsModesBecomeCurrent() {
        writesWorkspace();
        WorkspaceReviewScope selectedEmpty =
                new WorkspaceReviewScope(ReviewScopeMode.SELECTED, ReviewScopeMode.SELECTED, List.of(), List.of());
        when(coverageService.scope(any())).thenReturn(WorkspaceReviewScope.ALL, selectedEmpty);
        when(coverageService.wireScope(any())).thenReturn(wire(selectedEmpty));

        ReviewSettingsDTO view =
                service.update(context, new UpdateReviewSettingsRequestDTO(wire(selectedEmpty), null), tag(0));

        verify(configAudit).record(any());
        assertThat(current.getPeople()).isEqualTo(ReviewScopeMode.SELECTED);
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
        when(settings.findByWorkspaceId(1L)).thenReturn(Optional.of(current));
        when(workspaceRepository.findById(1L)).thenReturn(Optional.of(workspace));
    }

    private void writesWorkspace() {
        when(workspaceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(workspace));
        when(settings.hold(1L)).thenReturn(Optional.of(current));
    }

    private static EntityTagPrecondition tag(long revision) {
        return EntityTagPrecondition.parse("\"" + revision + "\"");
    }
}
