package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption.GitHubInstallationAccountKind;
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
import java.util.Set;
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
    private GitHubAppTokenService gitHubAppTokenService;

    @Mock
    private ConnectionService connectionService;

    @Mock
    private ConnectionQueries.SourceRemoval removals;

    @Mock
    private ConnectionQueries connections;

    @Mock
    private Connection connection;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private OrganizationService organizationService;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private PersonDataCopyFence copies;

    private GitHubInstallationLifecycle listener;

    private GitHubInstallationProvisioning provisioning;

    @BeforeEach
    void setUp() {
        var roots = new WorkspaceRootsAdapter(workspaceRepository, mock());
        var closing = new WorkspaceClosingAdapter(workspaceRepository);
        listener = new GitHubInstallationLifecycle(
                roots,
                roots,
                mock(),
                mock(),
                repositoryRepository,
                mock(RepositoryObservationStore.class),
                identityProviders,
                connectionService,
                mock(),
                new GitHubInstallationUsage(connections, removals),
                closing);
        provisioning = new GitHubInstallationProvisioning(
                roots,
                roots,
                mock(),
                mock(ErasedScmPeople.class),
                identityProviders,
                mock(),
                mock(),
                gitHubAppTokenService,
                organizationService,
                connectionService,
                mock(),
                copies);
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
        IntegrationRef ref = new IntegrationRef(IntegrationKind.GITHUB, 11L, Long.toString(INSTALLATION_ID));
        locked(workspace);
        when(connectionService.findReferenced(ref)).thenReturn(Optional.of(connection));
        when(removals.endsWorkspaceSource(eq(ref), any(), any())).thenReturn(true);

        assertThat(listener.closeWorkspaceForInstallation(INSTALLATION_ID)).contains(workspace);

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getClosingAt()).isNotNull();
        verify(connectionService)
                .disconnectForErasure(eq(connection), any(ConnectionService.TransitionRequest.class), isNull());
    }

    @Test
    void shouldCloseNothingWhenTheWorkspaceDoesNotUseTheInstallation() {
        Workspace workspace = workspace(11L, "acme");
        IntegrationRef ref = new IntegrationRef(IntegrationKind.GITHUB, 11L, Long.toString(INSTALLATION_ID));
        locked(workspace);
        when(connectionService.findReferenced(ref)).thenReturn(Optional.of(connection));
        when(removals.endsWorkspaceSource(eq(ref), any(), any())).thenReturn(false);

        assertThat(listener.closeWorkspaceForInstallation(INSTALLATION_ID)).isEmpty();

        assertThat(workspace.getClosingAt()).isNull();
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    /** An admin's disconnect can commit after the first answer; the answer after the disconnect decides. */
    @Test
    void shouldCloseNothingWhenAnAdminDisconnectsGitHubWhileTheUninstallIsHandled() {
        Workspace workspace = workspace(11L, "acme");
        IntegrationRef ref = new IntegrationRef(IntegrationKind.GITHUB, 11L, Long.toString(INSTALLATION_ID));
        locked(workspace);
        when(connectionService.findReferenced(ref)).thenReturn(Optional.of(connection));
        when(removals.endsWorkspaceSource(eq(ref), any(), any())).thenReturn(true, false);

        assertThat(listener.closeWorkspaceForInstallation(INSTALLATION_ID)).isEmpty();

        assertThat(workspace.getClosingAt()).isNull();
    }

    @Test
    void shouldCloseNothingWhenNoWorkspaceUsesTheInstallation() {
        when(workspaceRepository.findByInstallationIdForUpdate(INSTALLATION_ID)).thenReturn(Optional.empty());

        assertThat(listener.closeWorkspaceForInstallation(INSTALLATION_ID)).isEmpty();

        verifyNoInteractions(connectionService);
    }

    @Test
    void shouldReopenAClosedOrganizationWorkspaceButKeepAnAdminsPauseWhenTheOrganizationInstallsTheAppAgain() {
        Workspace workspace = workspace(11L, "acme");
        workspace.setAccountLogin("acme");
        workspace.suspend();
        workspace.close();
        when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(3L));
        when(workspaceRepository.findByInstallationIdForUpdate(INSTALLATION_ID)).thenReturn(Optional.empty());
        when(organizationService.findId(99L, 3L)).thenReturn(Optional.of(7L));
        when(workspaceRepository.findByOrganizationIdForUpdate(7L)).thenReturn(Optional.of(workspace));
        when(workspaceRepository.findByIdForUpdate(11L)).thenReturn(Optional.of(workspace));
        var organization = new Organization();
        organization.setId(7L);
        when(organizationService.upsertIdentity(99L, "acme", 3L)).thenReturn(organization);

        provisioning.createOrUpdateFromInstallation(
                INSTALLATION_ID,
                99L,
                "acme",
                GitHubInstallationAccountKind.ORGANIZATION,
                null,
                RepositorySelection.ALL);

        assertThat(workspace.getClosingAt()).isNull();
        assertThat(workspace.getPausedByAdminAt()).isNotNull();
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
    void installationEventsCannotReactivateAPurgedWorkspace() {
        Workspace workspace = workspace(11L, "acme");
        WorkspaceStatusFixture.markPurged(workspace);
        locked(workspace);

        Workspace result = provisioning.createOrUpdateFromInstallation(
                INSTALLATION_ID,
                99L,
                "acme",
                GitHubInstallationAccountKind.ORGANIZATION,
                null,
                RepositorySelection.ALL);

        assertThat(result).isNull();
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);
        verify(workspaceRepository, never()).save(workspace);
    }

    /**
     * An erasure takes the copy fence and then the person's identity. Provisioning takes the copy fence for the
     * connection, and the identity of a personal account's owner, so it takes the copy fence before it locks anything
     * (#6190).
     */
    @Test
    void provisioningTakesTheCopyFenceBeforeItLocksTheWorkspace() {
        Workspace workspace = workspace(11L, "acme");
        WorkspaceStatusFixture.markPurged(workspace);
        locked(workspace);

        provisioning.createOrUpdateFromInstallation(
                INSTALLATION_ID, 99L, "acme", GitHubInstallationAccountKind.USER, null, RepositorySelection.ALL);

        var order = inOrder(copies, workspaceRepository);
        order.verify(copies).holdForCapture();
        order.verify(workspaceRepository).findByInstallationIdForUpdate(INSTALLATION_ID);
    }

    @Test
    void newInstallationCannotReactivateThePurgedWorkspaceOfTheSameOrganization() {
        Workspace workspace = workspace(11L, "acme");
        workspace.setAccountLogin("acme");
        WorkspaceStatusFixture.markPurged(workspace);
        when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(3L));
        when(workspaceRepository.findByInstallationIdForUpdate(INSTALLATION_ID)).thenReturn(Optional.empty());
        when(organizationService.findId(99L, 3L)).thenReturn(Optional.of(7L));
        when(workspaceRepository.findByOrganizationIdForUpdate(7L)).thenReturn(Optional.of(workspace));

        Workspace result = provisioning.createOrUpdateFromInstallation(
                INSTALLATION_ID,
                99L,
                "acme",
                GitHubInstallationAccountKind.ORGANIZATION,
                null,
                RepositorySelection.ALL);

        assertThat(result).isNull();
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
        assertThat(workspace.getPausedByAdminAt()).isNotNull();
        assertThat(workspace.getPausedByProviderAt()).isNotNull();
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void githubActivationKeepsAnAdminsPause() {
        Workspace workspace = workspace(11L, "acme");
        workspace.suspend();
        locked(workspace);

        listener.resumeForInstallation(INSTALLATION_ID);

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getPausedByAdminAt()).isNotNull();
    }

    @Test
    void activationStillResumesALockedSuspendedWorkspace() {
        Workspace workspace = workspace(11L, "acme");
        workspace.suspendByProvider();
        locked(workspace);
        when(workspaceRepository.save(workspace)).thenReturn(workspace);

        assertThat(listener.resumeForInstallation(INSTALLATION_ID)).contains(workspace);

        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        verify(workspaceRepository).findByInstallationIdForUpdate(INSTALLATION_ID);
    }

    /** The installation's workspace, as the adapter's locking reads return it. */
    private void locked(Workspace workspace) {
        when(workspaceRepository.findByInstallationIdForUpdate(INSTALLATION_ID)).thenReturn(Optional.of(workspace));
        lenient().when(workspaceRepository.findByIdForUpdate(workspace.getId())).thenReturn(Optional.of(workspace));
        var inUse = new ConnectionQueries.ConnectionView(
                1L,
                IntegrationKind.GITHUB,
                IntegrationState.ACTIVE,
                new ConnectionConfig.GitHubAppConfig(INSTALLATION_ID, 1L, null, null, Set.of()),
                Long.toString(INSTALLATION_ID),
                null);
        lenient()
                .when(connections.findReferenced(
                        new IntegrationRef(IntegrationKind.GITHUB, workspace.getId(), Long.toString(INSTALLATION_ID))))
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
