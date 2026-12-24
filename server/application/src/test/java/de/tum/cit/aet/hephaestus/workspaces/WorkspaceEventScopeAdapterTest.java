package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;

/** A provider event reaches only an active workspace inside the scope filter, a removal notice also a paused one. */
class WorkspaceEventScopeAdapterTest extends BaseUnitTest {

    private static final long WS = 7L;

    @Mock
    private WorkspaceRepository workspaces;

    @Mock
    private WorkspaceScopeFilter scopeFilter;

    @Mock
    private Workspace workspace;

    private WorkspaceEventScopeAdapter scope;

    @BeforeEach
    void setUp() {
        scope = new WorkspaceEventScopeAdapter(workspaces, scopeFilter);
        lenient().when(workspaces.findById(WS)).thenReturn(Optional.of(workspace));
        lenient().when(workspace.getId()).thenReturn(WS);
        lenient().when(workspace.getStatus()).thenReturn(Workspace.WorkspaceStatus.ACTIVE);
        lenient().when(workspace.getAccountLogin()).thenReturn("acme");
        lenient().when(scopeFilter.isWorkspaceAllowed(workspace)).thenReturn(true);
    }

    @Test
    void shouldAdmitAnActiveWorkspaceInsideTheScopeFilter() {
        assertThat(scope.admitted(WS)).contains(new Admitted(WS, "acme"));
    }

    @ParameterizedTest
    @EnumSource(
            value = Workspace.WorkspaceStatus.class,
            names = {"SUSPENDED", "PURGED"})
    void shouldNotAdmitAnInactiveWorkspace(Workspace.WorkspaceStatus status) {
        when(workspace.getStatus()).thenReturn(status);

        assertThat(scope.admitted(WS)).isEmpty();
    }

    @Test
    void shouldAdmitAPausedWorkspaceForARemovalAlone() {
        when(workspace.getStatus()).thenReturn(Workspace.WorkspaceStatus.SUSPENDED);

        assertThat(scope.admittedWhilePaused(WS)).contains(new Admitted(WS, "acme"));
    }

    @Test
    void shouldNotAdmitAPurgedWorkspaceForARemoval() {
        when(workspace.getStatus()).thenReturn(Workspace.WorkspaceStatus.PURGED);

        assertThat(scope.admittedWhilePaused(WS)).isEmpty();
    }

    @Test
    void shouldNotAdmitAWorkspaceOutsideTheScopeFilter() {
        when(scopeFilter.isWorkspaceAllowed(workspace)).thenReturn(false);

        assertThat(scope.admitted(WS)).isEmpty();
        assertThat(scope.admittedWhilePaused(WS)).isEmpty();
    }

    @Test
    void shouldFindTheWorkspacesOfAnAccount() {
        when(workspaces.findAllByAccountLoginIgnoreCase("acme")).thenReturn(List.of(workspace));

        assertThat(scope.ofAccount("acme")).containsExactly(WS);
    }
}
