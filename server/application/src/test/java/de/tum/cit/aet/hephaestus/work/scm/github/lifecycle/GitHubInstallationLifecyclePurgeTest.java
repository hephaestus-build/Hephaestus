package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.OrganizationWorkspace;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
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
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;

class GitHubInstallationLifecyclePurgeTest extends BaseUnitTest {

    private static final long INSTALLATION_ID = 5001L;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private InstallationConnections installations;

    @Mock
    private ProviderUninstalls uninstalls;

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
                uninstalls,
                mock(),
                new GitHubInstallationUsage(connections),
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

    @ParameterizedTest
    @EnumSource(
            value = Workspace.WorkspaceStatus.class,
            names = {"SUSPENDED", "ACTIVE"})
    void statusTransitionStopsConsumptionOnlyForSuspension(Workspace.WorkspaceStatus status) {
        Workspace workspace = workspace(11L, "acme");
        boolean resume = status == Workspace.WorkspaceStatus.ACTIVE;
        if (resume) workspace.suspendByProvider();
        locked(workspace);
        when(workspaceRepository.save(workspace)).thenReturn(workspace);

        assertThat(
                        resume
                                ? listener.resumeForInstallation(INSTALLATION_ID)
                                : listener.suspendForInstallation(INSTALLATION_ID))
                .contains(workspace);

        assertThat(workspace.getStatus()).isEqualTo(status);
    }

    @Test
    void shouldCloseTheWorkspaceAndEraseNothingWhenGitHubReportsTheUninstallOfItsInstallation() {
        Workspace workspace = workspace(11L, "acme");
        locked(workspace);
        when(uninstalls.record(
                        eq(11L),
                        eq(IntegrationKind.GITHUB),
                        eq(Long.toString(INSTALLATION_ID)),
                        anyString(),
                        anyString(),
                        anyString()))
                .thenReturn(true);

        assertThat(listener.closeWorkspaceForInstallation(INSTALLATION_ID)).contains(workspace);

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getClosingAt()).isNotNull();
    }

    @Test
    void shouldCloseNothingWhenTheUninstallEndsNoActiveConnection() {
        Workspace workspace = workspace(11L, "acme");
        locked(workspace);
        when(uninstalls.record(
                        eq(11L),
                        eq(IntegrationKind.GITHUB),
                        eq(Long.toString(INSTALLATION_ID)),
                        anyString(),
                        anyString(),
                        anyString()))
                .thenReturn(false);

        assertThat(listener.closeWorkspaceForInstallation(INSTALLATION_ID)).isEmpty();

        assertThat(workspace.getClosingAt()).isNull();
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldCloseNothingWhenNoWorkspaceUsesTheInstallation() {
        when(installations.findWorkspaceId(INSTALLATION_ID)).thenReturn(Optional.empty());

        assertThat(listener.closeWorkspaceForInstallation(INSTALLATION_ID)).isEmpty();

        verifyNoInteractions(uninstalls);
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
    void statusEventsCannotReactivateAPurgedWorkspace() {
        Workspace workspace = workspace(11L, "acme");
        WorkspaceStatusFixture.markPurged(workspace);
        locked(workspace);

        assertThat(listener.resumeForInstallation(INSTALLATION_ID)).contains(workspace);
        assertThat(listener.suspendForInstallation(INSTALLATION_ID)).contains(workspace);

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);
        verify(workspaceRepository, never()).save(workspace);
    }

    @Test
    void repositorySelectionReplayCannotMutateAPurgedWorkspace() {
        Workspace workspace = workspace(11L, "acme");
        WorkspaceStatusFixture.markPurged(workspace);
        workspace.setRepositorySelection(RepositorySelection.SELECTED);
        locked(workspace);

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
        locked(workspace);

        listener.handleAccountRename(INSTALLATION_ID, "acme", "renamed", Instant.EPOCH);

        assertThat(workspace.getAccountLogin()).isEqualTo("acme");
        verify(workspaceRepository, never()).save(workspace);
    }

    @Test
    void shouldRefuseRepositoryRenameWhenTheGitHubProviderIsUnavailable() {
        Workspace workspace = workspace(11L, "acme");
        workspace.resume();
        workspace.setAccountLogin("acme");
        locked(workspace);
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

    @Test
    void githubActivationKeepsAnAdminsPause() {
        Workspace workspace = workspace(11L, "acme");
        workspace.suspend();
        locked(workspace);

        listener.resumeForInstallation(INSTALLATION_ID);

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getSuspendedByAdminAt()).isNotNull();
    }

    @Test
    void activationStillResumesALockedSuspendedWorkspace() {
        Workspace workspace = workspace(11L, "acme");
        workspace.suspendByProvider();
        locked(workspace);
        when(workspaceRepository.save(workspace)).thenReturn(workspace);

        assertThat(listener.resumeForInstallation(INSTALLATION_ID)).contains(workspace);

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        verify(workspaceRepository, atLeastOnce()).findByIdForUpdate(11L);
    }

    /** The installation's workspace, as the adapter's locking reads return it. */
    private void locked(Workspace workspace) {
        when(installations.findWorkspaceId(INSTALLATION_ID)).thenReturn(Optional.of(workspace.getId()));
        when(workspaceRepository.findByIdForUpdate(workspace.getId())).thenReturn(Optional.of(workspace));
        var inUse = new ConnectionQueries.ConnectionView(
                1L,
                IntegrationKind.GITHUB,
                ConnectionState.ACTIVE,
                new GitHubAppConfig(INSTALLATION_ID, 1L, null),
                Long.toString(INSTALLATION_ID),
                null);
        lenient()
                .when(connections.findByProviderAccountId(
                        workspace.getId(), IntegrationKind.GITHUB, Long.toString(INSTALLATION_ID)))
                .thenReturn(Optional.of(inUse));
        lenient().when(connections.findByWorkspaceId(workspace.getId())).thenReturn(List.of(inUse));
    }

    private static Workspace workspace(long id, String slug) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setWorkspaceSlug(slug);
        return workspace;
    }
}
