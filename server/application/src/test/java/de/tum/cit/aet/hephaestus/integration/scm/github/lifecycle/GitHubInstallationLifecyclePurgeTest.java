package de.tum.cit.aet.hephaestus.integration.scm.github.lifecycle;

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

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.integration.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.integration.scm.github.installation.adoption.GitHubInstallationAccountKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceStatusFixture;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceRootsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceResumeBlockedException;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;

class GitHubInstallationLifecyclePurgeTest extends BaseUnitTest {

    private static final long INSTALLATION_ID = 5001L;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private WorkspaceLifecycleService workspaceLifecycleService;

    @Mock
    private GitHubAppTokenService gitHubAppTokenService;

    @Mock
    private ConnectionService connectionService;

    @Mock
    private ConnectionQueries.SourceRemoval queries;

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
        listener = new GitHubInstallationLifecycle(
                roots,
                roots,
                mock(),
                mock(),
                repositoryRepository,
                mock(RepositoryObservationStore.class),
                identityProviders,
                connectionService,
                workspaceLifecycleService,
                mock(),
                mock(),
                new GitHubInstallationUsage(mock(), queries));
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
    @DisplayName("purgeWorkspaceForInstallation delegates to the canonical purge")
    void purgeWorkspaceForInstallation_delegatesToWorkspaceLifecycleService() {
        Workspace workspace = workspace(11L, "acme");
        IntegrationRef ref = new IntegrationRef(IntegrationKind.GITHUB, 11L, Long.toString(INSTALLATION_ID));
        locked(workspace);
        when(connectionService.findReferenced(ref)).thenReturn(Optional.of(connection));
        when(queries.endsWorkspaceSource(eq(ref), any(), any())).thenReturn(true);
        when(workspaceLifecycleService.purgeWorkspace("acme")).thenReturn(workspace);

        assertThat(listener.purgeWorkspaceForInstallation(INSTALLATION_ID)).contains(workspace);

        verify(connectionService)
                .disconnectForErasure(eq(connection), any(ConnectionService.TransitionRequest.class), any());
    }

    @Test
    void shouldPurgeNothingWhenTheWorkspaceDoesNotUseTheInstallation() {
        Workspace workspace = workspace(11L, "acme");
        IntegrationRef ref = new IntegrationRef(IntegrationKind.GITHUB, 11L, Long.toString(INSTALLATION_ID));
        locked(workspace);
        when(connectionService.findReferenced(ref)).thenReturn(Optional.of(connection));
        when(queries.endsWorkspaceSource(eq(ref), any(), any())).thenReturn(false);

        assertThat(listener.purgeWorkspaceForInstallation(INSTALLATION_ID)).isEmpty();

        verify(connectionService)
                .disconnectForErasure(eq(connection), any(ConnectionService.TransitionRequest.class), isNull());
        verifyNoInteractions(workspaceLifecycleService);
    }

    /** An admin's disconnect can commit after the first answer; the answer after the disconnect decides. */
    @Test
    void shouldPurgeNothingWhenAnAdminDisconnectsGitHubWhileTheUninstallIsHandled() {
        Workspace workspace = workspace(11L, "acme");
        IntegrationRef ref = new IntegrationRef(IntegrationKind.GITHUB, 11L, Long.toString(INSTALLATION_ID));
        locked(workspace);
        when(connectionService.findReferenced(ref)).thenReturn(Optional.of(connection));
        when(queries.endsWorkspaceSource(eq(ref), any(), any())).thenReturn(true, false);

        assertThat(listener.purgeWorkspaceForInstallation(INSTALLATION_ID)).isEmpty();

        verifyNoInteractions(workspaceLifecycleService);
    }

    @Test
    @DisplayName("an installation with no bound workspace purges nothing")
    void purgeWorkspaceForInstallation_withoutAWorkspace_isASilentNoOp() {
        when(workspaceRepository.findByInstallationIdForUpdate(INSTALLATION_ID)).thenReturn(Optional.empty());

        assertThat(listener.purgeWorkspaceForInstallation(INSTALLATION_ID)).isEmpty();

        verifyNoInteractions(workspaceLifecycleService);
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
    }

    private static Workspace workspace(long id, String slug) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setWorkspaceSlug(slug);
        return workspace;
    }
}
