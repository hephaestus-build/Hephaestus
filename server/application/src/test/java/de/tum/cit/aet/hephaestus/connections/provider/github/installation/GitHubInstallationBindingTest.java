package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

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

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.OrganizationWorkspace;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.RepositorySnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationBinding.Reported;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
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
    private static final long CONNECTION = 42L;

    @Mock
    private GitHubAppTokenService appTokens;

    @Mock
    private PersonDataCopyFence copies;

    @Mock
    private GitHubInstallations gitHubInstallations;

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @Mock
    private InstallationConnector connector;

    @Mock
    private WorkspaceScopeFilter scopeFilter;

    @Mock
    private StoredConnectionQuery connections;

    @Mock
    private ProviderUninstalls uninstalls;

    @Mock
    private ConnectionProblemRecorder recorder;

    @Mock
    private InstallationListener work;

    private GitHubInstallationBinding binding;

    @BeforeEach
    void setUp() {
        binding = new GitHubInstallationBinding(
                appTokens,
                copies,
                gitHubInstallations,
                workspaces,
                connector,
                scopeFilter,
                connections,
                uninstalls,
                recorder,
                work);
        lenient().when(scopeFilter.isOrganizationAllowed("acme")).thenReturn(true);
        lenient().when(appTokens.appId()).thenReturn(APP);
        lenient()
                .when(gitHubInstallations.hold(eq(INSTALLATION), eq(ACCOUNT), any()))
                .thenReturn(true);
    }

    @Test
    void shouldLookNoFurtherWhenTheOrganizationIsFiltered() {
        when(scopeFilter.isOrganizationAllowed("acme")).thenReturn(false);

        assertThat(report(AccountType.ORGANIZATION)).isEqualTo(new Reported(true, null, false));

        verify(gitHubInstallations).recordFiltered(INSTALLATION, ACCOUNT, "acme", AccountType.ORGANIZATION);
        verifyNoInteractions(work, connector, connections, workspaces);
    }

    @Test
    void shouldChangeNothingWhenTheReportNamesNoLogin() {
        var unnamed = new InstallationData(INSTALLATION, ACCOUNT, null, AccountType.ORGANIZATION, null, List.of());

        assertThat(binding.report(unnamed, null)).isEqualTo(new Reported(false, null, false));

        verifyNoInteractions(gitHubInstallations, work, connector, connections, workspaces);
    }

    @Test
    void shouldChangeNothingWhileTheInstallationIsMarkedSuspended() {
        when(appTokens.isInstallationMarkedSuspended(INSTALLATION)).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        verifyNoInteractions(gitHubInstallations, work, connector, connections, workspaces);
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

        var order = inOrder(copies, gitHubInstallations, connections, work, connector);
        order.verify(copies).holdForCapture();
        order.verify(gitHubInstallations).hold(INSTALLATION, ACCOUNT, accountType);
        order.verify(connections).findLatestWorkspaceId(IntegrationKind.GITHUB, Long.toString(INSTALLATION));
        if (accountType == AccountType.ORGANIZATION) order.verify(work).lockForOrganization(ACCOUNT);
        order.verify(work).provision(installation, RepositorySelection.SELECTED, null, null);
        order.verify(connector).toInstallation(WORKSPACE, APP, INSTALLATION, "acme", "install-bind-" + INSTALLATION);
        order.verify(gitHubInstallations).recordBound(INSTALLATION, ACCOUNT, accountType, WORKSPACE);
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
        when(gitHubInstallations.awaitsPerson(WORKSPACE, INSTALLATION)).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        verify(gitHubInstallations).recordBound(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION, WORKSPACE);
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
        when(connector.usesToken(WORKSPACE)).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isEqualTo(WORKSPACE);

        verify(work, never()).provision(any(), any(), any(), any());
        assertNothingBound();
        assertNothingRecorded();
    }

    @Test
    void shouldBindTheWorkspaceOfTheOrganizationWhenApprovalIsNeededForANewOne() {
        lenient().when(gitHubInstallations.awaitsDecision()).thenReturn(true);
        when(work.lockForOrganization(ACCOUNT)).thenReturn(Optional.of(new OrganizationWorkspace(WORKSPACE, false)));
        when(work.provision(any(), any(), eq(WORKSPACE), any())).thenReturn(Optional.of(WORKSPACE));

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isEqualTo(WORKSPACE);

        verify(connector).toInstallation(WORKSPACE, APP, INSTALLATION, "acme", "install-bind-" + INSTALLATION);
        verify(gitHubInstallations, never()).recordPending(anyLong(), any(), anyString(), any());
    }

    @Test
    void shouldLeaveNoRequestWhenTheInstallationIsDecided() {
        when(gitHubInstallations.isDecided(INSTALLATION)).thenReturn(true);
        lenient().when(gitHubInstallations.awaitsDecision()).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        verify(work, never()).provision(any(), any(), any(), any());
        assertNothingBound();
        assertNothingRecorded();
    }

    @Test
    void shouldOnlyRecordARequestWhenANewWorkspaceNeedsApproval() {
        when(gitHubInstallations.awaitsDecision()).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        assertOnlyRequested();
    }

    @Test
    void shouldOnlyRecordARequestWhenAnAdminDisconnectedTheWorkspaceOfTheAccount() {
        when(gitHubInstallations.belongsToDisconnectedWorkspace(ACCOUNT, AccountType.ORGANIZATION))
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
        lenient().when(gitHubInstallations.isDecided(INSTALLATION)).thenReturn(true);
        lenient().when(gitHubInstallations.awaitsDecision()).thenReturn(true);
        when(work.provision(any(), any(), any(), eq(4L))).thenReturn(Optional.of(WORKSPACE));

        assertThat(binding.adopt(installation(AccountType.ORGANIZATION), RepositorySelection.ALL, 4L))
                .contains(WORKSPACE);

        verify(gitHubInstallations).recordBound(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION, WORKSPACE);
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
        when(gitHubInstallations.hold(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION))
                .thenReturn(recordable);
        Supplier<String> connection = mock();
        when(connection.get()).thenReturn("stored");

        assertThat(binding.connect(
                        new VerifiedInstallation(installation, RepositorySelection.ALL), WORKSPACE, connection))
                .isEqualTo("stored");

        var order = inOrder(gitHubInstallations, work, connection);
        order.verify(gitHubInstallations).hold(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION);
        order.verify(work).provision(installation, RepositorySelection.ALL, WORKSPACE, null);
        order.verify(connection).get();
        order.verify(gitHubInstallations, times(recordable ? 1 : 0))
                .recordBound(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION, WORKSPACE);
    }

    @Test
    void shouldHoldTheInstallationAndTheWorkspaceBeforeTheConnectionEnds() {
        known("ACTIVE");

        binding.end(INSTALLATION);

        var order = inOrder(gitHubInstallations, workspaces, uninstalls);
        order.verify(gitHubInstallations).hold(INSTALLATION);
        order.verify(workspaces).findStateForUpdate(WORKSPACE);
        order.verify(uninstalls)
                .record(
                        eq(WORKSPACE),
                        eq(IntegrationKind.GITHUB),
                        eq(Long.toString(INSTALLATION)),
                        anyString(),
                        anyString(),
                        anyString());
        order.verify(gitHubInstallations).forgetUnadopted(INSTALLATION);
        verifyNoInteractions(work);
    }

    @Test
    void shouldEndNothingWhenNoWorkspaceKnowsTheUninstalledInstallation() {
        binding.end(INSTALLATION);

        verify(gitHubInstallations).forgetUnadopted(INSTALLATION);
        verifyNoInteractions(uninstalls);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReportWhatGitHubSaysAboutTheActiveConnection(boolean suspended) {
        known("ACTIVE");
        activeConnectionOf(INSTALLATION);

        binding.reportSuspension(INSTALLATION, suspended);

        verify(recorder).report(CONNECTION, WORKSPACE, ConnectionProblemType.PROVIDER_SUSPENDED, !suspended);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReportNothingAboutTheConnectionThatReplacedTheInstallation(boolean suspended) {
        known("ACTIVE");
        activeConnectionOf(INSTALLATION + 1);

        binding.reportSuspension(INSTALLATION, suspended);

        verifyNoInteractions(recorder);
    }

    @Test
    void shouldRequestTheSyncOfTheResumedWorkspace() {
        state("ACTIVE");

        binding.requestSync(INSTALLATION);

        verify(work).onInstallationSyncRequested(WORKSPACE);
    }

    @Test
    void shouldRequestNoSyncWhenTheConnectionWaitsForAPerson() {
        state("ACTIVE");
        when(gitHubInstallations.awaitsPerson(WORKSPACE, INSTALLATION)).thenReturn(true);

        binding.requestSync(INSTALLATION);

        verifyNoInteractions(work);
    }

    @ParameterizedTest
    @EnumSource(
            value = Workspace.WorkspaceStatus.class,
            names = {"SUSPENDED", "PURGED"})
    void shouldRequestNoSyncWhenTheWorkspaceIsNotActive(Workspace.WorkspaceStatus status) {
        state(status.name());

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
        when(connections.findLatestWorkspaceId(IntegrationKind.GITHUB, Long.toString(INSTALLATION)))
                .thenReturn(Optional.of(WORKSPACE));
        when(workspaces.findStateForUpdate(WORKSPACE)).thenReturn(Optional.of(stateOf(status)));
    }

    private void activeConnectionOf(long installationId) {
        when(connections.findActive(WORKSPACE, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(new StoredConnection(
                        WORKSPACE,
                        new ConnectionFencingToken(CONNECTION, IntegrationKind.GITHUB, 1L, 1L),
                        true,
                        new GitHubAppConfig(installationId, APP, "https://github.com"),
                        false,
                        null)));
    }

    private void state(String status) {
        when(connections.findLatestWorkspaceId(IntegrationKind.GITHUB, Long.toString(INSTALLATION)))
                .thenReturn(Optional.of(WORKSPACE));
        when(workspaces.findState(WORKSPACE)).thenReturn(Optional.of(stateOf(status)));
    }

    private static WorkspaceState stateOf(String status) {
        return new WorkspaceState(WORKSPACE, "acme", status, "ACTIVE".equals(status));
    }

    private void assertOnlyRequested() {
        verify(gitHubInstallations).recordPending(INSTALLATION, ACCOUNT, "acme", AccountType.ORGANIZATION);
        verify(gitHubInstallations, never()).recordBound(anyLong(), any(), any(), anyLong());
        verify(work, never()).provision(any(), any(), any(), any());
        assertNothingBound();
    }

    private void assertNothingBound() {
        verify(connector, never()).toInstallation(anyLong(), anyLong(), anyLong(), any(), anyString());
    }

    private void assertNothingRecorded() {
        verify(gitHubInstallations, never()).recordBound(anyLong(), any(), any(), anyLong());
        verify(gitHubInstallations, never()).recordPending(anyLong(), any(), anyString(), any());
    }
}
