package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** A provider event reaches only an active workspace inside the scope filter, a removal notice also a paused one. */
class WorkspaceEventScopeAdapterTest extends BaseUnitTest {

    private static final long WS = 7L;

    @Mock
    private WorkspaceRepository workspaces;

    @Mock
    private RepositoryToMonitorRepository monitors;

    @Mock
    private WorkspaceScopeFilter scopeFilter;

    private final Workspace workspace = TestEntities.workspace(WS);
    private WorkspaceEventScopeAdapter scope;

    @BeforeEach
    void setUp() {
        scope = new WorkspaceEventScopeAdapter(workspaces, monitors, scopeFilter);
        lenient().when(workspaces.findById(WS)).thenReturn(Optional.of(workspace));
        workspace.setAccountLogin("acme");
        lenient().when(scopeFilter.isWorkspaceAllowed(workspace)).thenReturn(true);
    }

    @Test
    void shouldAdmitAnActiveWorkspaceInsideTheScopeFilter() {
        assertThat(scope.admitted(WS)).contains(new Admitted(WS, "acme"));
    }

    @Test
    void shouldAdmitAPausedWorkspaceForARemovalAlone() {
        workspace.suspend();

        assertThat(scope.admitted(WS)).isEmpty();
        assertThat(scope.admittedWhilePaused(WS)).contains(new Admitted(WS, "acme"));
    }

    @Test
    void shouldNotAdmitAPurgedWorkspace() {
        workspace.markPurged();

        assertThat(scope.admitted(WS)).isEmpty();
        assertThat(scope.admittedWhilePaused(WS)).isEmpty();
    }

    @Test
    void shouldNotAdmitAWorkspaceOutsideTheScopeFilter() {
        when(scopeFilter.isWorkspaceAllowed(workspace)).thenReturn(false);

        assertThat(scope.admitted(WS)).isEmpty();
        assertThat(scope.admittedWhilePaused(WS)).isEmpty();
    }

    @Test
    void shouldListOnlyTheMonitoredRepositoriesThatTheScopeFilterAllows() {
        workspace.setRepositoriesToMonitor(Set.of(monitored("acme/app"), monitored("acme/secret")));
        when(scopeFilter.isRepositoryAllowed("acme/app")).thenReturn(true);
        when(scopeFilter.isRepositoryAllowed("acme/secret")).thenReturn(false);

        assertThat(scope.monitoredRepositories(WS)).containsExactly("acme/app");
    }

    @Test
    void shouldFindTheWorkspacesThatMonitorARepository() {
        when(monitors.findWorkspaceIdsByNameWithOwner("acme/app")).thenReturn(List.of(WS, 9L));

        assertThat(scope.monitoring("acme/app")).containsExactly(WS, 9L);
    }

    @Test
    void shouldFindTheWorkspacesOfAnAccount() {
        when(workspaces.findAllByAccountLoginIgnoreCase("acme")).thenReturn(List.of(workspace));

        assertThat(scope.ofAccount("acme")).containsExactly(WS);
    }

    private static RepositoryToMonitor monitored(String nameWithOwner) {
        var repository = new RepositoryToMonitor();
        repository.setNameWithOwner(nameWithOwner);
        return repository;
    }
}
