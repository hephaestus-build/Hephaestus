package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent.Deactivated;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent.RemovedAtProvider;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent.SuspensionReported;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.OrganizationWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceStatusFixture;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceClosingAdapter;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceRootsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceResumeBlockedException;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;

class GitHubInstallationLifecyclePurgeTest extends BaseUnitTest {

    private static final long INSTALLATION_ID = 5001L;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private InstallationConnections installations;

    @Mock
    private ConnectionQueries connections;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private OrganizationService organizationService;

    @Mock
    private IdentityProviderLookup identityProviders;

    private GitHubInstallationLifecycle listener;

    private GitHubInstallationProvisioning provisioning;

    @BeforeEach
    void setUp() {
        var roots = new WorkspaceRootsAdapter(workspaceRepository, mock(), mock());
        var closing = new WorkspaceClosingAdapter(workspaceRepository);
        listener = new GitHubInstallationLifecycle(
                roots,
                installations,
                roots,
                mock(),
                mock(),
                repositoryRepository,
                mock(RepositoryObservationStore.class),
                identityProviders,
                connections,
                closing);
        provisioning = new GitHubInstallationProvisioning(
                roots,
                roots,
                mock(),
                mock(),
                mock(ErasedScmPeople.class),
                identityProviders,
                mock(),
                mock(),
                organizationService);
    }

    @Test
    void shouldCloseTheWorkspaceWhenGitHubRemovedItsInstallation() {
        Workspace workspace = workspace(11L, "acme");
        locked(workspace);

        listener.onRemovedAtProvider(new RemovedAtProvider(1L, 11L, IntegrationKind.GITHUB));

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getClosingAt()).isNotNull();
    }

    @Test
    void shouldPauseTheWorkspaceUntilGitHubEndsTheSuspension() {
        Workspace workspace = workspace(11L, "acme");
        locked(workspace);

        listener.onSuspensionReported(suspension(IntegrationKind.GITHUB, true));
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        listener.onSuspensionReported(suspension(IntegrationKind.GITHUB, false));
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldPauseOnceWhenGitHubReportsTheSameSuspensionTwice() {
        Workspace workspace = workspace(11L, "acme");
        locked(workspace);
        listener.onSuspensionReported(suspension(IntegrationKind.GITHUB, true));
        var paused = workspace.getSuspendedByProviderAt();

        listener.onSuspensionReported(suspension(IntegrationKind.GITHUB, true));

        assertThat(workspace.getSuspendedByProviderAt()).isNotNull().isEqualTo(paused);
        verify(workspaceRepository, times(1)).save(workspace);
    }

    /** The first event is GitHub's report, the second the end of the connection. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepAnAdminsPauseWhenGitHubsPauseEnds(boolean reported) {
        Workspace workspace = workspace(11L, "acme");
        workspace.suspend();
        workspace.suspendByProvider();
        locked(workspace);

        if (reported) listener.onSuspensionReported(suspension(IntegrationKind.GITHUB, false));
        else listener.onDeactivated(new Deactivated(1L, 11L, IntegrationKind.GITHUB));

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getSuspendedByAdminAt()).isNotNull();
        assertThat(workspace.getSuspendedByProviderAt()).isNull();
    }

    @Test
    void shouldLeaveTheWorkspaceUnchangedWhenTheEventIsAboutAnotherProvider() {
        listener.onRemovedAtProvider(new RemovedAtProvider(1L, 11L, IntegrationKind.SLACK));
        listener.onDeactivated(new Deactivated(1L, 11L, IntegrationKind.GITLAB));
        listener.onSuspensionReported(suspension(IntegrationKind.GITLAB, true));

        verifyNoInteractions(workspaceRepository);
    }

    private static SuspensionReported suspension(IntegrationKind kind, boolean suspended) {
        return new SuspensionReported(1L, 11L, kind, suspended);
    }

    @Test
    void shouldReopenAClosedOrganizationWorkspaceButKeepAnAdminsPauseWhenTheOrganizationInstallsTheAppAgain() {
        Workspace workspace = workspace(11L, "acme");
        workspace.setAccountLogin("acme");
        workspace.suspend();
        workspace.close();
        when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(3L));
        when(organizationService.findId(99L, 3L)).thenReturn(Optional.of(7L));
        when(workspaceRepository.findByOrganizationIdForUpdate(7L)).thenReturn(Optional.of(workspace));

        assertThat(provisioning.lockForOrganization(99L)).contains(new OrganizationWorkspace(11L, false));

        assertThat(workspace.getClosingAt()).isNull();
        assertThat(workspace.getSuspendedByAdminAt()).isNotNull();
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldRefuseAnAdminResumeWhileTheWorkspaceIsClosed() {
        var workspace = workspace(11L, "acme");
        workspace.close();

        assertThatThrownBy(workspace::resume).isInstanceOf(WorkspaceResumeBlockedException.class);
        assertThat(workspace.resumeByProvider()).isFalse();
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getClosingAt()).isNotNull();
    }

    @Test
    void newInstallationCannotReactivateThePurgedWorkspaceOfTheSameOrganization() {
        Workspace workspace = workspace(11L, "acme");
        workspace.setAccountLogin("acme");
        WorkspaceStatusFixture.markPurged(workspace);
        when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(3L));
        when(organizationService.findId(99L, 3L)).thenReturn(Optional.of(7L));
        when(workspaceRepository.findByOrganizationIdForUpdate(7L)).thenReturn(Optional.of(workspace));

        assertThat(provisioning.lockForOrganization(99L)).contains(new OrganizationWorkspace(11L, true));

        verify(workspaceRepository, never()).save(workspace);
    }

    @Test
    void repositorySelectionReplayCannotMutateAPurgedWorkspace() {
        Workspace workspace = workspace(11L, "acme");
        WorkspaceStatusFixture.markPurged(workspace);
        workspace.setRepositorySelection(RepositorySelection.SELECTED);
        installed(workspace);

        assertThat(listener.updateRepositorySelection(INSTALLATION_ID, RepositorySelection.ALL))
                .isEmpty();

        assertThat(workspace.getRepositorySelection()).isEqualTo(RepositorySelection.SELECTED);
        verify(workspaceRepository, never()).save(workspace);
    }

    @Test
    void renameReplayCannotMutateAPurgedWorkspace() {
        Workspace workspace = workspace(11L, "acme");
        WorkspaceStatusFixture.markPurged(workspace);
        workspace.setAccountLogin("acme");
        installed(workspace);

        listener.handleAccountRename(INSTALLATION_ID, "acme", "renamed", Instant.EPOCH);

        assertThat(workspace.getAccountLogin()).isEqualTo("acme");
        verify(workspaceRepository, never()).save(workspace);
    }

    @Test
    void shouldRefuseRepositoryRenameWhenTheGitHubProviderIsUnavailable() {
        Workspace workspace = workspace(11L, "acme");
        workspace.resume();
        workspace.setAccountLogin("acme");
        connected(workspace);
        when(identityProviders.findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> listener.handleAccountRename(INSTALLATION_ID, "acme", "renamed", Instant.EPOCH))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("IdentityProvider for GitHub not found");

        verifyNoInteractions(repositoryRepository);
    }

    @Test
    void adminResumeCannotClearEitherPauseWhileTheProviderStillSuspendsWork() {
        var workspace = workspace(11L, "acme");
        workspace.suspend();
        workspace.suspendByProvider();

        assertThatThrownBy(workspace::resume).isInstanceOf(WorkspaceResumeBlockedException.class);
        assertThat(workspace.getSuspendedByAdminAt()).isNotNull();
        assertThat(workspace.getSuspendedByProviderAt()).isNotNull();
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    /** The workspace, as the adapter's locking reads return it. */
    private void locked(Workspace workspace) {
        when(workspaceRepository.findByIdForUpdate(workspace.getId())).thenReturn(Optional.of(workspace));
    }

    /** The same workspace, found by the installation. */
    private void installed(Workspace workspace) {
        locked(workspace);
        when(installations.findWorkspaceId(INSTALLATION_ID)).thenReturn(Optional.of(workspace.getId()));
    }

    /** The active connection of the workspace names the installation. */
    private void connected(Workspace workspace) {
        installed(workspace);
        var inUse = new ConnectionQueries.ConnectionView(
                1L, IntegrationKind.GITHUB, ConnectionState.ACTIVE, Long.toString(INSTALLATION_ID), null);
        when(connections.findByProviderAccountId(
                        workspace.getId(), IntegrationKind.GITHUB, Long.toString(INSTALLATION_ID)))
                .thenReturn(Optional.of(inUse));
    }

    private static Workspace workspace(long id, String slug) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setWorkspaceSlug(slug);
        return workspace;
    }
}
