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
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.OrganizationWorkspace;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.RepositorySnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationBinding.Reported;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
    private WorkspaceProviderAccounts accounts;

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
    private WorkspaceSetup work;

    private GitHubInstallationBinding binding;

    @BeforeEach
    void setUp() {
        binding = new GitHubInstallationBinding(
                appTokens,
                copies,
                gitHubInstallations,
                workspaces,
                accounts,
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

        assertThat(report(AccountType.ORGANIZATION)).isEqualTo(new Reported(true, null));

        verify(gitHubInstallations).recordFiltered(INSTALLATION, ACCOUNT, "acme", AccountType.ORGANIZATION);
        verifyNoInteractions(work, connector, connections, workspaces);
    }

    @Test
    void shouldChangeNothingWhenTheReportNamesNoLogin() {
        var unnamed = new InstallationData(INSTALLATION, ACCOUNT, null, AccountType.ORGANIZATION, null, List.of());

        assertThat(binding.report(unnamed, null)).isEqualTo(new Reported(false, null));

        verifyNoInteractions(gitHubInstallations, work, connector, connections, workspaces);
    }

    @Test
    void shouldBindNothingWhenGitHubSuspendsTheReportedInstallation() {
        binding.reportSuspended(installation(AccountType.ORGANIZATION));

        verifyNoInteractions(gitHubInstallations, work, connector, connections, workspaces);
    }

    @Test
    void shouldRecordTheFilterWhenGitHubSuspendsAnInstallationOfAFilteredOrganization() {
        when(scopeFilter.isOrganizationAllowed("acme")).thenReturn(false);

        binding.reportSuspended(installation(AccountType.ORGANIZATION));

        verify(gitHubInstallations).recordFiltered(INSTALLATION, ACCOUNT, "acme", AccountType.ORGANIZATION);
        verifyNoInteractions(work, connector, connections, workspaces);
    }

    /**
     * An erasure takes the copy fence and then the person's identity, so the copy fence comes first (#6190). The
     * installation comes before every workspace and connection row, and the record of the binding after the connection.
     */
    @ParameterizedTest
    @EnumSource(AccountType.class)
    void shouldHoldTheInstallationBeforeTheWorkspaceAndBindBeforeTheRepositories(AccountType accountType) {
        var repository = new RepositorySnapshot(9001L, "acme/hello", "hello", false, Instant.EPOCH);
        var installation = new InstallationData(INSTALLATION, ACCOUNT, "acme", accountType, null, List.of(repository));
        when(work.provision(installation, RepositorySelection.SELECTED, null, null))
                .thenReturn(Optional.of(WORKSPACE));

        assertThat(binding.report(installation, RepositorySelection.SELECTED))
                .isEqualTo(new Reported(false, WORKSPACE));

        var order = inOrder(copies, gitHubInstallations, connections, work, connector);
        order.verify(copies).holdForCapture();
        order.verify(gitHubInstallations).hold(INSTALLATION, ACCOUNT, accountType);
        order.verify(connections).findInstallationWorkspaceId(INSTALLATION);
        if (accountType == AccountType.ORGANIZATION) order.verify(work).lockForOrganization(ACCOUNT);
        order.verify(work).provision(installation, RepositorySelection.SELECTED, null, null);
        order.verify(connector).toInstallation(WORKSPACE, APP, INSTALLATION, "acme", "install-bind-" + INSTALLATION);
        order.verify(gitHubInstallations).recordBound(INSTALLATION, ACCOUNT, accountType, WORKSPACE);
        order.verify(work).addRepositories(INSTALLATION, List.of(repository));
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
        when(work.lockForOrganization(ACCOUNT))
                .thenReturn(Optional.of(new OrganizationWorkspace(WORKSPACE, true, false)));

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        verify(work, never()).provision(any(), any(), any(), any());
        verifyNoInteractions(connector);
        assertNothingRecorded();
    }

    /** Also when the workspace reads GitHub with a token: after the deletion, nothing else reports the installation. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveTheInstallationWaitingWhileTheWorkspaceOfTheOrganizationIsBeingDeleted(boolean token) {
        when(work.lockForOrganization(ACCOUNT))
                .thenReturn(Optional.of(new OrganizationWorkspace(WORKSPACE, false, true)));
        lenient().when(connector.usesToken(WORKSPACE)).thenReturn(token);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        verify(work, never()).provision(any(), any(), any(), any());
        assertNothingBound();
        verify(gitHubInstallations).recordPending(INSTALLATION, ACCOUNT, "acme", AccountType.ORGANIZATION);
    }

    @ParameterizedTest
    @CsvSource({
        // policy asks, organization has a workspace, it uses a token, filter allows
        "true,  false, false, true,  APPROVAL",
        "true,  true,  false, true,  CONNECTION",
        "true,  true,  true,  true,  APPROVAL",
        "true,  true,  false, false, APPROVAL",
        "false, false, false, true,  CONNECTION",
        "false, true,  false, true,  CONNECTION",
        "false, false, false, false, APPROVAL",
    })
    void shouldForeseeAnApprovalOnlyWhenNothingElseGivesTheInstallationItsWorkspace(
            boolean policyAsks, boolean hasWorkspace, boolean token, boolean allowed, GitHubInstallationWait expected) {
        lenient().when(gitHubInstallations.requiresApproval()).thenReturn(policyAsks);
        when(work.findForOrganization(ACCOUNT))
                .thenReturn(
                        hasWorkspace
                                ? Optional.of(new OrganizationWorkspace(WORKSPACE, false, false))
                                : Optional.empty());
        lenient().when(connector.usesToken(WORKSPACE)).thenReturn(token);
        when(scopeFilter.isOrganizationAllowed("acme")).thenReturn(allowed);

        assertThat(binding.foresee(ACCOUNT, "acme", AccountType.ORGANIZATION))
                .isEqualTo(new GitHubInstallationBinding.Outlook(expected, hasWorkspace));
        verify(work, never()).lockForOrganization(anyLong());
    }

    /** Under each policy: the deletion comes first, and an adoption before its end is refused. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldForeseeTheDeletionOfTheOrganizationsWorkspaceUnderEachPolicy(boolean policyAsks) {
        lenient().when(gitHubInstallations.requiresApproval()).thenReturn(policyAsks);
        when(work.findForOrganization(ACCOUNT))
                .thenReturn(Optional.of(new OrganizationWorkspace(WORKSPACE, false, true)));

        assertThat(binding.foresee(ACCOUNT, "acme", AccountType.ORGANIZATION))
                .isEqualTo(new GitHubInstallationBinding.Outlook(GitHubInstallationWait.DELETION, false));
    }

    @Test
    void shouldReturnTheWorkspaceUnchangedWhenItReadsGitHubWithAToken() {
        when(work.lockForOrganization(ACCOUNT))
                .thenReturn(Optional.of(new OrganizationWorkspace(WORKSPACE, false, false)));
        when(connector.usesToken(WORKSPACE)).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isEqualTo(WORKSPACE);

        verify(work, never()).provision(any(), any(), any(), any());
        assertNothingBound();
        assertNothingRecorded();
    }

    @Test
    void shouldBindTheWorkspaceOfTheOrganizationWhenApprovalIsNeededForANewOne() {
        lenient().when(gitHubInstallations.requiresApproval()).thenReturn(true);
        when(work.lockForOrganization(ACCOUNT))
                .thenReturn(Optional.of(new OrganizationWorkspace(WORKSPACE, false, false)));
        when(work.provision(any(), any(), eq(WORKSPACE), any())).thenReturn(Optional.of(WORKSPACE));

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isEqualTo(WORKSPACE);

        verify(connector).toInstallation(WORKSPACE, APP, INSTALLATION, "acme", "install-bind-" + INSTALLATION);
        verify(gitHubInstallations, never()).recordPending(anyLong(), any(), anyString(), any());
    }

    @Test
    void shouldBindTheEarlierWorkspaceOfAPersonalAccountWhenApprovalIsNeededForANewOne() {
        lenient().when(gitHubInstallations.requiresApproval()).thenReturn(true);
        when(gitHubInstallations.lockWorkspaceOfPerson(ACCOUNT)).thenReturn(Optional.of(WORKSPACE));
        when(work.provision(any(), any(), eq(WORKSPACE), any())).thenReturn(Optional.of(WORKSPACE));

        assertThat(report(AccountType.USER).workspaceId()).isEqualTo(WORKSPACE);

        verify(gitHubInstallations).reopen(WORKSPACE);
        verify(connector).toInstallation(WORKSPACE, APP, INSTALLATION, "acme", "install-bind-" + INSTALLATION);
        verify(gitHubInstallations).recordBound(INSTALLATION, ACCOUNT, AccountType.USER, WORKSPACE);
    }

    @Test
    void shouldReopenNoWorkspaceWhenTheInstallationIsDeclinedOrItsPersonIsErased() {
        lenient().when(gitHubInstallations.lockWorkspaceOfPerson(ACCOUNT)).thenReturn(Optional.of(WORKSPACE));
        when(gitHubInstallations.isDecided(INSTALLATION)).thenReturn(true);
        assertThat(report(AccountType.USER).workspaceId()).isNull();

        when(gitHubInstallations.isDecided(INSTALLATION)).thenReturn(false);
        when(gitHubInstallations.hold(INSTALLATION, ACCOUNT, AccountType.USER)).thenReturn(false);
        assertThat(report(AccountType.USER).workspaceId()).isNull();

        verify(gitHubInstallations, never()).lockWorkspaceOfPerson(anyLong());
        assertNothingBound();
    }

    @Test
    void shouldLeaveNoRequestWhenTheInstallationIsDecided() {
        when(gitHubInstallations.isDecided(INSTALLATION)).thenReturn(true);
        lenient().when(gitHubInstallations.requiresApproval()).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        verify(work, never()).provision(any(), any(), any(), any());
        assertNothingBound();
        assertNothingRecorded();
    }

    @Test
    void shouldOnlyRecordARequestWhenANewWorkspaceNeedsApproval() {
        when(gitHubInstallations.requiresApproval()).thenReturn(true);

        assertThat(report(AccountType.ORGANIZATION).workspaceId()).isNull();

        assertOnlyRequested();
    }

    @Test
    void shouldOnlyRecordARequestWhileSomeoneIsConnectingAWorkspace() {
        when(gitHubInstallations.isSomeoneConnecting()).thenReturn(true);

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
        lenient().when(gitHubInstallations.requiresApproval()).thenReturn(true);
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

        var order = inOrder(gitHubInstallations, workspaces, connections, work, connection);
        order.verify(gitHubInstallations).hold(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION);
        order.verify(workspaces).findStateForUpdate(WORKSPACE);
        order.verify(connections).findAll(WORKSPACE, IntegrationKind.GITHUB);
        order.verify(work).provision(installation, RepositorySelection.ALL, WORKSPACE, null);
        order.verify(connection).get();
        order.verify(gitHubInstallations, times(recordable ? 1 : 0))
                .recordBound(INSTALLATION, ACCOUNT, AccountType.ORGANIZATION, WORKSPACE);
    }

    /** The erasure can have missed the workspace, so each way to bind an erased person's account leaves it to the purge. */
    @Test
    void shouldLeaveTheLoginToThePurgeWhenTheAccountBelongsToAnErasedPerson() {
        when(gitHubInstallations.hold(INSTALLATION, ACCOUNT, AccountType.USER)).thenReturn(false);
        when(work.provision(any(), any(), any(), any())).thenReturn(Optional.of(WORKSPACE));

        report(AccountType.USER);

        var order = inOrder(connector);
        order.verify(connector).toInstallation(WORKSPACE, APP, INSTALLATION, "acme", "install-bind-" + INSTALLATION);
        order.verify(connector).leaveLoginToPurge(WORKSPACE);
        assertNothingRecorded();
    }

    @Test
    void shouldLeaveTheLoginToThePurgeWhenAnErasedPersonsConnectionWaitsForAPerson() {
        known("ACTIVE");
        when(gitHubInstallations.hold(INSTALLATION, ACCOUNT, AccountType.USER)).thenReturn(false);
        when(gitHubInstallations.awaitsPerson(WORKSPACE, INSTALLATION)).thenReturn(true);

        report(AccountType.USER);

        verify(connector).leaveLoginToPurge(WORKSPACE);
    }

    @Test
    void shouldLeaveTheLoginToThePurgeAfterTheConnectionRowWhenAPersonConnectsAnErasedPersonsAccount() {
        when(gitHubInstallations.hold(INSTALLATION, ACCOUNT, AccountType.USER)).thenReturn(false);
        Supplier<String> connection = mock();
        when(connection.get()).thenReturn("stored");

        binding.connect(
                new VerifiedInstallation(installation(AccountType.USER), RepositorySelection.ALL),
                WORKSPACE,
                connection);

        var order = inOrder(connection, connector);
        order.verify(connection).get();
        order.verify(connector).leaveLoginToPurge(WORKSPACE);
    }

    @Test
    void shouldLeaveNothingToThePurgeWhenTheReportDoesNotNameTheAccountById() {
        when(work.provision(any(), any(), any(), any())).thenReturn(Optional.of(WORKSPACE));

        binding.report(new InstallationData(INSTALLATION, null, "acme", AccountType.USER, null, List.of()), null);

        verify(connector).toInstallation(WORKSPACE, APP, INSTALLATION, "acme", "install-bind-" + INSTALLATION);
        verify(connector, never()).leaveLoginToPurge(anyLong());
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
        verify(appTokens).forget(INSTALLATION);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReportNothingAboutTheConnectionThatReplacedTheInstallation(boolean suspended) {
        known("ACTIVE");
        activeConnectionOf(INSTALLATION + 1);

        binding.reportSuspension(INSTALLATION, suspended);

        verifyNoInteractions(recorder);
    }

    private Reported report(AccountType accountType) {
        return binding.report(installation(accountType), RepositorySelection.SELECTED);
    }

    private static InstallationData installation(AccountType accountType) {
        return new InstallationData(INSTALLATION, ACCOUNT, "acme", accountType, null, List.of());
    }

    /** The installation has the workspace already. */
    private void known(String status) {
        when(connections.findInstallationWorkspaceId(INSTALLATION)).thenReturn(Optional.of(WORKSPACE));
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
