package de.tum.cit.aet.hephaestus.connections.scm.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.WorkspaceConnector;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization.VerifiedInstallation;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.OrganizationWorkspace;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.RepositorySnapshot;
import de.tum.cit.aet.hephaestus.connections.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.scm.github.installation.GitHubInstallationBinding.Reported;
import de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption.GitHubInstallationRequests;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;

class GitHubInstallationBindingTest extends BaseUnitTest {

    private static final long INSTALLATION = 5001L;
    private static final long ACCOUNT = 99L;
    private static final long WORKSPACE = 11L;
    private static final long APP = 7L;

    @Mock
    private GitHubAppTokenService appTokens;

    @Mock
    private PersonDataCopyFence copies;

    @Mock
    private GitHubInstallationRequests requests;

    @Mock
    private WorkspaceLocks workspaceLocks;

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @Mock
    private WorkspaceConnector connector;

    @Mock
    private WorkspaceScopeFilter scopeFilter;

    @Mock
    private ProvisioningListener work;

    private GitHubInstallationBinding binding;

    @BeforeEach
    void setUp() {
        binding = new GitHubInstallationBinding(
                appTokens, copies, requests, workspaceLocks, workspaces, connector, scopeFilter, work);
        lenient().when(scopeFilter.isOrganizationAllowed("acme")).thenReturn(true);
        lenient().when(appTokens.getConfiguredAppId()).thenReturn(APP);
        lenient().when(requests.hold(eq(INSTALLATION), eq(ACCOUNT), any())).thenReturn(true);
    }

    @Test
    void shouldLookNoFurtherWhenTheOrganizationIsFiltered() {
        when(scopeFilter.isOrganizationAllowed("acme")).thenReturn(false);

        assertThat(report(AccountType.ORGANIZATION)).isEqualTo(new Reported(true, null, false));

        verify(requests).recordFiltered(INSTALLATION, ACCOUNT, "acme", AccountType.ORGANIZATION);
        verifyNoInteractions(work, connector, workspaceLocks);
    }

    @Test
    void shouldChangeNothingWhenTheReportNamesNoLogin() {
        var unnamed = new InstallationData(INSTALLATION, ACCOUNT, null, AccountType.ORGANIZATION, null, List.of());

        assertThat(binding.report(unnamed, null)).isEqualTo(new Reported(false, null, false));

        verifyNoInteractions(requests, work, connector, workspaceLocks);
    }

    @Test
    void shouldChangeNothingWhileTheInstallationIsMarkedSuspended() {
        when(appTokens.isInstallationMarkedSuspended(INSTALLATION)).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        verifyNoInteractions(requests, work, connector, workspaceLocks);
    }

    /**
     * An erasure takes the copy fence and then the person's identity, so the copy fence comes first (#6190). The
     * installation comes before every workspace and connection row, and the record of the binding after the connection.
     */
    @ParameterizedTest
    @EnumSource(AccountType.class)
    void shouldHoldTheInstallationBeforeTheWorkspaceAndBindBeforeTheRepositories(AccountType accountType) {
        when(connector.toInstallation(WORKSPACE, APP, INSTALLATION, "acme", "install-bind-" + INSTALLATION))
                .thenReturn(true);
        var repository = new RepositorySnapshot(9001L, "acme/hello", "hello", false, Instant.EPOCH);
        var installation = new InstallationData(INSTALLATION, ACCOUNT, "acme", accountType, null, List.of(repository));
        when(work.provision(installation, RepositorySelection.SELECTED, null, null))
                .thenReturn(Optional.of(WORKSPACE));

        assertThat(binding.report(installation, RepositorySelection.SELECTED))
                .isEqualTo(new Reported(false, WORKSPACE, true));

        var order = inOrder(copies, requests, workspaceLocks, work, connector);
        order.verify(copies).holdForCapture();
        order.verify(requests).hold(INSTALLATION, ACCOUNT, accountType);
        order.verify(workspaceLocks).lockByInstallation(INSTALLATION);
        if (accountType == AccountType.ORGANIZATION) order.verify(work).lockForOrganization(ACCOUNT);
        order.verify(work).provision(installation, RepositorySelection.SELECTED, null, null);
        order.verify(connector).toInstallation(WORKSPACE, APP, INSTALLATION, "acme", "install-bind-" + INSTALLATION);
        order.verify(requests).recordBound(INSTALLATION, ACCOUNT, accountType, WORKSPACE);
        order.verify(work).onRepositoriesAdded(INSTALLATION, List.of(repository));
    }

    @Test
    void shouldReportNoActivationWhenTheConnectionToTheInstallationIsAlreadyActive() {
        known("ACTIVE");
        when(work.provision(any(), any(), eq(WORKSPACE), any())).thenReturn(Optional.of(WORKSPACE));

        assertThat(report(AccountType.ORGANIZATION)).isEqualTo(new Reported(false, WORKSPACE, false));
    }

    @Test
    void shouldNotAskForAnOrganizationWhenThePersonalAccountHasNoWorkspace() {
        when(work.provision(any(), any(), any(), any())).thenReturn(Optional.of(WORKSPACE));

        report(AccountType.USER);

        verify(work, never()).lockForOrganization(anyLong());
    }

    @Test
    void shouldLeaveAPurgedWorkspaceWhenItsInstallationIsReportedAgain() {
        known("PURGED");

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        verifyNoInteractions(work, connector);
        assertNothingRecorded();
    }

    @Test
    void shouldOnlyRecordTheBindingWhenTheConnectionWaitsForAPerson() {
        known("ACTIVE");
        when(requests.awaitsPerson(WORKSPACE, INSTALLATION)).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        verify(requests).recordBound(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION, WORKSPACE);
        verifyNoInteractions(work, connector);
    }

    @Test
    void shouldLeaveNoRequestWhenTheWorkspaceOfTheOrganizationIsPurged() {
        when(work.lockForOrganization(ACCOUNT)).thenReturn(Optional.of(new OrganizationWorkspace(WORKSPACE, true)));

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        verify(work, never()).provision(any(), any(), any(), any());
        verifyNoInteractions(connector);
        assertNothingRecorded();
    }

    @Test
    void shouldReturnTheWorkspaceUnchangedWhenItReadsGitHubWithAToken() {
        when(work.lockForOrganization(ACCOUNT)).thenReturn(Optional.of(new OrganizationWorkspace(WORKSPACE, false)));
        when(connector.usesGitHubToken(WORKSPACE)).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isEqualTo(WORKSPACE);

        verify(work, never()).provision(any(), any(), any(), any());
        assertNothingBound();
        assertNothingRecorded();
    }

    @Test
    void shouldBindTheWorkspaceOfTheOrganizationWhenApprovalIsNeededForANewOne() {
        lenient().when(requests.requiresApproval()).thenReturn(true);
        when(work.lockForOrganization(ACCOUNT)).thenReturn(Optional.of(new OrganizationWorkspace(WORKSPACE, false)));
        when(work.provision(any(), any(), eq(WORKSPACE), any())).thenReturn(Optional.of(WORKSPACE));

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isEqualTo(WORKSPACE);

        verify(connector).toInstallation(WORKSPACE, APP, INSTALLATION, "acme", "install-bind-" + INSTALLATION);
        verify(requests, never()).recordPending(anyLong(), any(), anyString(), any());
    }

    @Test
    void shouldLeaveNoRequestWhenTheInstallationIsDecided() {
        when(requests.isDecided(INSTALLATION)).thenReturn(true);
        lenient().when(requests.requiresApproval()).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        verify(work, never()).provision(any(), any(), any(), any());
        assertNothingBound();
        assertNothingRecorded();
    }

    @Test
    void shouldOnlyRecordARequestWhenANewWorkspaceNeedsApproval() {
        when(requests.requiresApproval()).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        assertOnlyRequested();
    }

    @Test
    void shouldOnlyRecordARequestWhenAnAdminDisconnectedTheWorkspaceOfTheAccount() {
        when(requests.belongsToDisconnectedWorkspace(ACCOUNT, AccountType.ORGANIZATION))
                .thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        assertOnlyRequested();
    }

    @Test
    void shouldRecordNothingWhenTheAccountCannotBeStored() {
        when(work.provision(any(), any(), any(), any())).thenReturn(Optional.empty());

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        assertNothingBound();
        assertNothingRecorded();
    }

    @Test
    void shouldCreateTheWorkspaceForTheAdminWhoAdoptsADeclinedInstallation() {
        lenient().when(requests.isDecided(INSTALLATION)).thenReturn(true);
        lenient().when(requests.requiresApproval()).thenReturn(true);
        when(work.provision(any(), any(), any(), eq(4L))).thenReturn(Optional.of(WORKSPACE));

        assertThat(binding.adopt(installation(AccountType.ORGANIZATION), RepositorySelection.ALL, 4L))
                .contains(WORKSPACE);

        verify(requests).recordBound(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION, WORKSPACE);
    }

    /** The failure leaves the transaction, so it takes the workspace of {@code provision} back. */
    @Test
    void shouldFailWhenAnAdminDisconnectsBetweenTheCheckAndTheBind() {
        known("ACTIVE");
        when(work.provision(any(), any(), eq(WORKSPACE), any())).thenReturn(Optional.of(WORKSPACE));
        doThrow(new IllegalStateException("Only a person can connect"))
                .when(connector)
                .toInstallation(anyLong(), anyLong(), anyLong(), any(), anyString());

        assertThatThrownBy(() -> report(AccountType.ORGANIZATION)).isInstanceOf(IllegalStateException.class);

        assertNothingRecorded();
    }

    /** The webhook takes the installation and then the workspace, so a person's connection does the same. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLinkTheOrganizationBeforeTheConnectionRowAndRecordTheBindingAfterItWhenAPersonConnects(
            boolean recordable) {
        var installation = installation(AccountType.ORGANIZATION);
        when(requests.hold(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION)).thenReturn(recordable);
        Supplier<String> connection = mock();
        when(connection.get()).thenReturn("stored");

        assertThat(binding.connect(
                        new VerifiedInstallation(installation, RepositorySelection.ALL), WORKSPACE, connection))
                .isEqualTo("stored");

        var order = inOrder(requests, work, connection);
        order.verify(requests).hold(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION);
        order.verify(work).provision(installation, RepositorySelection.ALL, WORKSPACE, null);
        order.verify(connection).get();
        order.verify(requests, times(recordable ? 1 : 0))
                .recordBound(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION, WORKSPACE);
    }

    @Test
    void shouldHoldTheInstallationBeforeItsWorkspaceClosesWhenItEnds() {
        binding.end(INSTALLATION);

        var order = inOrder(requests, work);
        order.verify(requests).hold(INSTALLATION);
        order.verify(work).onInstallationDeleted(INSTALLATION);
        order.verify(requests).forgetUnadopted(INSTALLATION);
    }

    @Test
    void shouldRequestTheSyncOfTheResumedWorkspace() {
        state("ACTIVE", true);

        binding.requestSync(INSTALLATION);

        verify(work).onInstallationSyncRequested(WORKSPACE);
    }

    @Test
    void shouldRequestNoSyncWhenTheConnectionWaitsForAPerson() {
        state("ACTIVE", true);
        when(requests.awaitsPerson(WORKSPACE, INSTALLATION)).thenReturn(true);

        binding.requestSync(INSTALLATION);

        verifyNoInteractions(work);
    }

    @ParameterizedTest
    @EnumSource(
            value = Workspace.WorkspaceStatus.class,
            names = {"SUSPENDED", "PURGED"})
    void shouldRequestNoSyncWhenTheWorkspaceIsNotActive(Workspace.WorkspaceStatus status) {
        state(status.name(), false);

        binding.requestSync(INSTALLATION);

        verifyNoInteractions(work);
    }

    private Reported report(AccountType accountType) {
        return binding.report(installation(accountType), RepositorySelection.SELECTED);
    }

    private static InstallationData installation(AccountType accountType) {
        return new InstallationData(INSTALLATION, ACCOUNT, "acme", accountType, null, List.of());
    }

    /** The installation has the workspace already. */
    private void known(String status) {
        when(workspaceLocks.lockByInstallation(INSTALLATION)).thenReturn(Optional.of(new Workspace()));
        state(status, "ACTIVE".equals(status));
    }

    private void state(String status, boolean active) {
        when(workspaces.findStateByInstallationId(INSTALLATION))
                .thenReturn(Optional.of(new WorkspaceState(WORKSPACE, "acme", status, active)));
    }

    private void assertOnlyRequested() {
        verify(requests).recordPending(INSTALLATION, ACCOUNT, "acme", AccountType.ORGANIZATION);
        verify(requests, never()).recordBound(anyLong(), any(), any(), anyLong());
        verify(work, never()).provision(any(), any(), any(), any());
        assertNothingBound();
    }

    private void assertNothingBound() {
        verify(connector, never()).toInstallation(anyLong(), anyLong(), anyLong(), any(), anyString());
    }

    private void assertNothingRecorded() {
        verify(requests, never()).recordBound(anyLong(), any(), any(), anyLong());
        verify(requests, never()).recordPending(anyLong(), any(), anyString(), any());
    }
}
