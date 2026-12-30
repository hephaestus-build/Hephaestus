package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.ActingItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryRef;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositoryMonitorQueryAdapter;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.WorkspaceRepositoryMonitorsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PracticeReviewCoverageServiceTest extends BaseUnitTest {
    final RepositoryToMonitorRepository monitors = mock(RepositoryToMonitorRepository.class);
    final ReviewScopeRepositoryRepository targets = mock(ReviewScopeRepositoryRepository.class);
    final MonitoredRepositoryQuery indexed = mock(MonitoredRepositoryQuery.class);
    final WorkItems items = mock(WorkItems.class);
    final ProductItemQuery productItems = mock(ProductItemQuery.class);
    final RepositoryMonitorQueryAdapter monitorQuery = new RepositoryMonitorQueryAdapter(monitors);
    final ReviewSettingsRepository scope = mock(ReviewSettingsRepository.class);
    final ActingItems acting = mock(ActingItems.class);
    final PracticeReviewCoverageService service = new PracticeReviewCoverageService(
            scope,
            new ReviewRepositorySelection(targets),
            monitorQuery,
            new WorkspaceRepositoryMonitorsAdapter(monitors, mock(SyncedWorkspaces.class), mock()),
            items,
            indexed,
            mock(MembershipReviewSelection.class),
            productItems,
            acting);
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
        when(scope.modes(1L))
                .thenReturn(Optional.of(new ReviewSettingsRepository.Modes(ReviewScopeMode.ALL, ReviewScopeMode.ALL)));
        var first = new RepositoryToMonitor();
        first.setId(8L);
        var second = new RepositoryToMonitor();
        second.setId(9L);
        when(monitors.findByWorkspaceId(1L)).thenReturn(List.of(first, second));
        when(targets.findByWorkspaceId(1L))
                .thenReturn(List.of(
                        new ReviewScopeRepository(1L, 8L, List.of("main")),
                        new ReviewScopeRepository(1L, 9L, List.of())));
        when(indexed.repositories(1)).thenReturn(Map.of(2L, new MonitoredRepositoryRef(2, 8, "owner/repo")));

        assertThat(service.summary(WorkspacePortFixtures.reviewWorkspace(workspace), 0)
                        .selectedRepositories())
                .isEqualTo(2);
        when(scope.modes(1L))
                .thenReturn(
                        Optional.of(new ReviewSettingsRepository.Modes(ReviewScopeMode.SELECTED, ReviewScopeMode.ALL)));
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
    void workStaysInScopeOnlyWhileItsRepositoryAndItsCurrentBaseBranchAre() {
        var scope = new WorkspaceReviewScope(
                ReviewScopeMode.SELECTED,
                ReviewScopeMode.ALL,
                List.of(new ReviewRepositoryTarget(2L, List.of("main")), new ReviewRepositoryTarget(3L, List.of())),
                List.of());
        var pull = new ItemRef(1L, 20L, new ItemKind("scm.pull_request"), 42L, 2L, null);
        var issue = new ItemRef(1L, 21L, new ItemKind("scm.issue"), 43L, 2L, null);
        var repository = new ItemRef(1L, 2L, new ItemKind("scm.repository"), 2L, null, null);
        when(items.repositoryItemId(1L, 20L)).thenReturn(2L);
        when(items.repositoryItemId(1L, 21L)).thenReturn(2L);
        when(items.repositoryItemId(1L, 2L)).thenReturn(2L);
        when(items.repositoryItemId(1L, 30L)).thenReturn(3L);
        when(items.repositoryItemId(1L, 40L)).thenReturn(4L);
        when(items.repositoryItemId(1L, 50L)).thenReturn(null);
        when(productItems.find(1L, 20L)).thenReturn(Optional.of(pull));
        when(productItems.find(1L, 21L)).thenReturn(Optional.of(issue));
        when(productItems.find(1L, 2L)).thenReturn(Optional.of(repository));
        when(productItems.pin(pull, null))
                .thenReturn(ItemFixtures.snapshot(pull, Map.of("baseBranch", "main"))
                        .build())
                .thenReturn(ItemFixtures.snapshot(pull, Map.of("baseBranch", "release"))
                        .build())
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "not visible"));

        assertThat(service.admitsWork(1L, scope, 20L))
                .as("selected base branch")
                .isTrue();
        assertThat(service.admitsWork(1L, scope, 20L))
                .as("moved to another base branch")
                .isFalse();
        assertThat(service.admitsWork(1L, scope, 20L))
                .as("unreadable work is no scope decision")
                .isTrue();
        assertThat(service.admitsWork(1L, scope, 21L))
                .as("an issue has no base branch")
                .isTrue();
        assertThat(service.admitsWork(1L, scope, 2L))
                .as("a scan of a repository with selected branches")
                .isTrue();
        verify(productItems, never()).pin(eq(repository), any());
        assertThat(service.admitsWork(1L, scope, 30L))
                .as("a repository with every branch")
                .isTrue();
        assertThat(service.admitsWork(1L, scope, 40L))
                .as("a repository that left the scope")
                .isFalse();
        assertThat(service.admitsWork(1L, scope, 50L))
                .as("work without a repository")
                .isTrue();
        assertThat(service.admitsWork(1L, WorkspaceReviewScope.ALL, 40L)).isTrue();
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
        when(indexed.repositories(1)).thenReturn(Map.of(2L, new MonitoredRepositoryRef(2, 8, "owner/repo")));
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
        when(indexed.repositories(1)).thenReturn(Map.of(2L, new MonitoredRepositoryRef(2, 8, "owner/repo")));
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
                        new MonitoredRepositoryRef(2, 8, "owner/repo"),
                        3L,
                        new MonitoredRepositoryRef(3, 9, "owner/repo")));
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
    void shouldCountAChoiceOfEitherImportForTheConnectionThatReviews() {
        when(indexed.repositories(1))
                .thenReturn(Map.of(
                        2L, new MonitoredRepositoryRef(2, 8, "group/project"),
                        3L, new MonitoredRepositoryRef(3, 9, "group/project")));
        when(acting.replacedRepositories(1)).thenReturn(Map.of(3L, 2L));
        when(targets.findByWorkspaceId(1L))
                .thenReturn(List.of(
                        new ReviewScopeRepository(1L, 8L, List.of("main")),
                        new ReviewScopeRepository(1L, 9L, List.of("dev"))));

        assertThat(new ReviewRepositorySelection(targets).indexedTargets(1, Map.of(8L, 2L, 9L, 2L)))
                .singleElement()
                .satisfies(target -> assertThat(target.baseBranches()).containsExactlyInAnyOrder("main", "dev"));
        assertThat(service.fromWire(
                                1,
                                new WorkspaceReviewScopeDTO(
                                        ReviewScopeMode.SELECTED,
                                        ReviewScopeMode.ALL,
                                        List.of(
                                                new ReviewScopeRepositoryDTO("2", List.of("main")),
                                                new ReviewScopeRepositoryDTO("3", List.of())),
                                        List.of()))
                        .repositories())
                .containsExactly(new ReviewRepositoryTarget(2, List.of()));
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
