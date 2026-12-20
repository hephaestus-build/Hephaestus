package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryRef;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.WorkspaceReviewRepositories;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceCommandsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceQueriesAdapter;
import de.tum.cit.aet.hephaestus.workspaces.review.dto.ReviewScopeRepositoryDTO;
import de.tum.cit.aet.hephaestus.workspaces.review.dto.WorkspaceReviewScopeDTO;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewRepositoryTarget;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PracticeReviewCoverageServiceTest extends BaseUnitTest {
    final RepositoryToMonitorRepository monitors = mock(RepositoryToMonitorRepository.class);
    final ReviewScopeRepositoryRepository targets = mock(ReviewScopeRepositoryRepository.class);
    final MonitoredRepositoryQuery indexed = mock(MonitoredRepositoryQuery.class);
    final ProductItemRepository items = mock(ProductItemRepository.class);
    final WorkspaceQueriesAdapter queries = new WorkspaceQueriesAdapter(
            mock(WorkspaceRepository.class), monitors, targets, mock(WorkspaceQueryService.class));
    final PracticeReviewCoverageService service = new PracticeReviewCoverageService(
            queries,
            new WorkspaceCommandsAdapter(mock(WorkspaceRepository.class), monitors, targets),
            items,
            indexed,
            mock(MembershipReviewSelection.class),
            new WorkspaceReviewRepositories(queries, indexed));
    Workspace workspace;

    @BeforeEach
    void setUp() {
        workspace = new Workspace();
        workspace.setId(1L);
        lenient().when(monitors.findByWorkspaceId(1L)).thenReturn(List.of());
        lenient().when(targets.findByWorkspaceId(1L)).thenReturn(List.of());
    }

    @Test
    void shouldCountOnlyIndexedSelectionsWhenReviewScopeChangesFromAllToSelected() {
        var first = new RepositoryToMonitor();
        first.setId(8L);
        var second = new RepositoryToMonitor();
        second.setId(9L);
        when(monitors.findByWorkspaceId(1L)).thenReturn(List.of(first, second));
        when(targets.findByWorkspaceId(1L))
                .thenReturn(List.of(
                        new ReviewScopeRepository(1L, 8L, List.of("main")),
                        new ReviewScopeRepository(1L, 9L, List.of())));
        when(indexed.repositories(1)).thenReturn(Map.of(2L, new MonitoredRepositoryRef(2, 8, "owner/repo", "main")));

        assertThat(service.summary(WorkspacePortFixtures.reviewWorkspace(workspace), 0)
                        .selectedRepositories())
                .isEqualTo(2);
        workspace.getReviewSettings().setReviewScopeRepositories(ReviewScopeMode.SELECTED);
        var selected = WorkspacePortFixtures.reviewWorkspace(workspace);
        assertThat(service.summary(selected, 0).selectedRepositories()).isEqualTo(1);
        assertThat(service.scope(selected).repositories())
                .containsExactly(new ReviewRepositoryTarget(2, List.of("main")));
    }

    @Test
    void emptySelectedScopeAdmitsNoRepositoryOrPerson() {
        var selected =
                new WorkspaceReviewScope(ReviewScopeMode.SELECTED, ReviewScopeMode.SELECTED, List.of(), List.of());
        assertThat(selected.admits(2L, "main", 1L)).isFalse();
    }

    @Test
    void branchRestrictionIsAppliedOnlyToBranchWork() {
        var selected = new WorkspaceReviewScope(
                ReviewScopeMode.SELECTED,
                ReviewScopeMode.ALL,
                List.of(new ReviewRepositoryTarget(2L, List.of("main"))),
                List.of());
        assertThat(selected.admitsRepository(2L, "feature", true)).isFalse();
        assertThat(selected.admitsRepository(2L, null, false)).isTrue();
    }

    @Test
    void generatedPathsRejectUnknownRepositoryWithoutChangingMonitors() {
        assertThatThrownBy(() -> service.patchGeneratedPaths(
                        WorkspacePortFixtures.reviewWorkspace(workspace), Map.of("3", List.of("dist/**"))))
                .isInstanceOf(InvalidReviewScopeException.class);
    }

    @Test
    void generatedPathsHaveAReset() {
        var monitor = new RepositoryToMonitor();
        monitor.setId(8L);
        monitor.setNameWithOwner("owner/repo");
        when(indexed.repositories(1)).thenReturn(Map.of(2L, new MonitoredRepositoryRef(2, 8, "owner/repo", "main")));
        monitor.setGeneratedPaths(List.of("dist/**"));
        when(monitors.findByWorkspaceId(1L)).thenReturn(List.of(monitor));
        when(monitors.lockForGeneratedPaths(1L, Set.of(8L))).thenReturn(List.of(monitor));
        service.patchGeneratedPaths(WorkspacePortFixtures.reviewWorkspace(workspace), Map.of("2", List.of()));
        assertThat(monitor.getGeneratedPaths()).isEmpty();
    }

    @Test
    void wildcardPatternsAreNormalizedBeforePersistence() {
        var monitor = new RepositoryToMonitor();
        monitor.setNativeId(1L);
        monitor.setId(8L);
        monitor.setNameWithOwner("owner/repo");
        when(indexed.repositories(1)).thenReturn(Map.of(2L, new MonitoredRepositoryRef(2, 8, "owner/repo", "main")));
        when(monitors.findByWorkspaceId(1L)).thenReturn(List.of(monitor));
        when(monitors.lockForGeneratedPaths(1L, Set.of(8L))).thenReturn(List.of(monitor));
        service.patchGeneratedPaths(
                WorkspacePortFixtures.reviewWorkspace(workspace), Map.of("2", List.of("dist/**", "dist/**")));
        assertThat(monitor.getGeneratedPaths()).containsExactly("dist/**");
    }

    @Test
    void equalProviderRepositoryNamesRemainDifferentNativeSelections() {
        when(indexed.repositories(1))
                .thenReturn(Map.of(
                        2L,
                        new MonitoredRepositoryRef(2, 8, "owner/repo", "main"),
                        3L,
                        new MonitoredRepositoryRef(3, 9, "owner/repo", "main")));
        var selection = service.fromWire(
                1,
                new WorkspaceReviewScopeDTO(
                        ReviewScopeMode.SELECTED,
                        ReviewScopeMode.ALL,
                        List.of(new ReviewScopeRepositoryDTO("3", List.of("main"))),
                        List.of()));
        assertThat(selection.repositories()).containsExactly(new ReviewRepositoryTarget(3, List.of("main")));
        assertThat(selection.admitsRepository(3L, "main", true)).isTrue();
        assertThat(selection.admitsRepository(2L, "main", true)).isFalse();
    }

    @Test
    void anOverflowingScopeIdIsInvalidInput() {
        assertThatThrownBy(() -> service.fromWire(
                        1,
                        new WorkspaceReviewScopeDTO(
                                ReviewScopeMode.SELECTED,
                                ReviewScopeMode.ALL,
                                List.of(new ReviewScopeRepositoryDTO("999999999999999999999999", List.of())),
                                List.of())))
                .isInstanceOf(InvalidReviewScopeException.class);
    }
}
