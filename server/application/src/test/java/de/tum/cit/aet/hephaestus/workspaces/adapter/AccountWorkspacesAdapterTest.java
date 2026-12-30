package de.tum.cit.aet.hephaestus.workspaces.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceStatusFixture;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceTransitions;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces.State;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots.Organizations;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class AccountWorkspacesAdapterTest extends BaseUnitTest {
    private final Organizations links = mock(Organizations.class);

    private static final long WORKSPACE = 11L;
    private static final long ORGANIZATION = 7L;

    @Mock
    private WorkspaceRepository workspaces;

    private final Workspace workspace = new Workspace();

    private AccountWorkspacesAdapter accounts;

    @BeforeEach
    void setUp() {
        workspace.setId(WORKSPACE);
        workspace.setWorkspaceSlug("acme");
        workspace.setAccountLogin("acme");
        accounts = new AccountWorkspacesAdapter(
                workspaces,
                links,
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                new WorkspaceTransitions(mock(), workspaces, mock()));
    }

    @Test
    void shouldCloseTheWorkspaceWhenTheAppWasRemoved() {
        when(workspaces.findByIdForUpdate(WORKSPACE)).thenReturn(Optional.of(workspace));

        assertThat(accounts.close(WORKSPACE)).isTrue();

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getClosingAt()).isNotNull();
    }

    @Test
    void shouldReopenAClosedWorkspaceButKeepAnAdminsPauseWhenTheOrganizationInstallsTheAppAgain() {
        workspace.suspend();
        workspace.close();
        ofTheOrganization();

        assertThat(accounts.lockForOrganization(ORGANIZATION)).contains(new State(WORKSPACE, false, false, false));

        assertThat(workspace.getClosingAt()).isNull();
        assertThat(workspace.getSuspendedByAdminAt()).isNotNull();
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldNotReopenAClosedWorkspaceWhileItsDeletionRuns() {
        workspace.close();
        WorkspaceStatusFixture.requestDeletion(workspace);
        ofTheOrganization();

        assertThat(accounts.lockForOrganization(ORGANIZATION)).contains(new State(WORKSPACE, false, true, true));

        assertThat(workspace.getClosingAt()).isNotNull();
        verify(workspaces, never()).save(workspace);
    }

    @Test
    void shouldNotReopenThePurgedWorkspaceOfTheOrganization() {
        WorkspaceStatusFixture.markPurged(workspace);
        ofTheOrganization();

        assertThat(accounts.lockForOrganization(ORGANIZATION))
                .map(State::purged)
                .contains(true);

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);
        verify(workspaces, never()).save(workspace);
    }

    private void ofTheOrganization() {
        when(links.workspaceOf(ORGANIZATION)).thenReturn(Optional.of(WORKSPACE));
        when(workspaces.findByIdForUpdate(WORKSPACE)).thenReturn(Optional.of(workspace));
    }
}
