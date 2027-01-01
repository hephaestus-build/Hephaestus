package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceTransitions;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class AccountWorkspacesAdapterTest extends BaseUnitTest {

    private static final long WORKSPACE = 11L;

    @Mock
    private WorkspaceRepository workspaces;

    private final Workspace workspace = new Workspace();

    private AccountWorkspacesAdapter accounts;

    @BeforeEach
    void setUp() {
        workspace.setId(WORKSPACE);
        workspace.setWorkspaceSlug("acme");
        workspace.setAccountLogin("acme");
        accounts =
                new AccountWorkspacesAdapter(workspaces, mock(), new WorkspaceTransitions(mock(), workspaces, mock()));
    }

    @Test
    void shouldCloseTheWorkspaceWhenTheAppWasRemoved() {
        when(workspaces.findByIdForUpdate(WORKSPACE)).thenReturn(Optional.of(workspace));

        assertThat(accounts.close(WORKSPACE)).isTrue();

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getClosingAt()).isNotNull();
    }
}
