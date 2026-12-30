package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceStatusFixture;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceRootsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceResumeBlockedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitHubInstallationLifecyclePurgeTest extends BaseUnitTest {

    private static final long INSTALLATION_ID = 5001L;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private RecordedConnections recorded;

    @Mock
    private ActiveConnections connections;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private InstallationConnections installations;

    private GitHubInstallationLifecycle listener;

    @Mock
    private WorkspaceRoots workspaceRoots;

    @BeforeEach
    void setUp() {
        var roots = new WorkspaceRootsAdapter(workspaceRepository, mock(), mock());
        listener = new GitHubInstallationLifecycle(
                workspaceRoots,
                recorded,
                roots,
                mock(),
                mock(),
                repositoryRepository,
                mock(RepositoryObservationStore.class),
                identityProviders,
                connections,
                installations);
    }

    @Test
    void shouldRefuseAnAdminResumeWhileTheWorkspaceIsClosed() {
        var workspace = workspace(11L, "acme");
        workspace.close();

        assertThatThrownBy(workspace::resume).isInstanceOf(WorkspaceResumeBlockedException.class);
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getClosingAt()).isNotNull();
    }

    @Test
    void renameReplayCannotMutateAPurgedWorkspace() {
        Workspace workspace = workspace(11L, "acme");
        WorkspaceStatusFixture.markPurged(workspace);
        workspace.setAccountLogin("acme");
        connected(workspace, ConnectionState.DISCONNECTED);

        listener.handleAccountRename(INSTALLATION_ID, 31L, "acme", "renamed", Instant.EPOCH);

        assertThat(workspace.getAccountLogin()).isEqualTo("acme");
        verify(workspaceRepository, never()).save(workspace);
    }

    @Test
    void shouldRefuseRepositoryRenameWhenTheGitHubProviderIsUnavailable() {
        Workspace workspace = workspace(11L, "acme");
        workspace.resume();
        workspace.setAccountLogin("acme");
        connected(workspace, ConnectionState.ACTIVE);
        when(installations.renameInstallation(
                        11L,
                        ActiveConnectionFixtures.gitHubApp(1L, INSTALLATION_ID).fencingToken(),
                        31L,
                        "acme",
                        "renamed"))
                .thenReturn(true);
        when(identityProviders.findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> listener.handleAccountRename(INSTALLATION_ID, 31L, "acme", "renamed", Instant.EPOCH))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("IdentityProvider for GitHub not found");

        verify(workspaceRoots).renameAccount(11L, 1L, "renamed");
        verifyNoInteractions(repositoryRepository);
    }

    /** The workspace, as the adapter's locking reads return it. */
    private void locked(Workspace workspace) {
        when(workspaceRepository.findByIdForUpdate(workspace.getId())).thenReturn(Optional.of(workspace));
    }

    /** The connection of the workspace names the installation. A purge ends it. */
    private void connected(Workspace workspace, ConnectionState state) {
        locked(workspace);
        when(recorded.findInstallationWorkspaceId(INSTALLATION_ID)).thenReturn(Optional.of(workspace.getId()));
        when(connections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .thenReturn(
                        state == ConnectionState.ACTIVE
                                ? Optional.of(ActiveConnectionFixtures.gitHubApp(1L, INSTALLATION_ID))
                                : Optional.empty());
    }

    private static Workspace workspace(long id, String slug) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setWorkspaceSlug(slug);
        return workspace;
    }
}
