package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.FirstRepository;
import de.tum.cit.aet.hephaestus.connections.connection.InstalledAccounts;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationBinding.Reported;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces.State;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;

class GitHubInstallationBindingTest extends BaseUnitTest {

    private static final long INSTALLATION = 5001L;
    private static final long PROVIDER = 3L;
    private static final long ACCOUNT = 99L;
    private static final long ORGANIZATION = 7L;
    private static final long WORKSPACE = 11L;
    private static final long APP = 8L;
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
    private AccountWorkspaces accountWorkspaces;

    @Mock
    private WorkspaceRoots workspaceRoots;

    @Mock
    private StoredConnectionQuery connections;

    @Mock
    private ProviderUninstalls uninstalls;

    @Mock
    private ConnectionProblemRecorder recorder;

    @Mock
    private ConnectionProvisioning provisioning;

    @Mock
    private SourceProviderNamespaces namespaces;

    @Mock
    private ConnectedRepositories repositories;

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
                accountWorkspaces,
                connections,
                uninstalls,
                recorder,
                new InstalledAccounts(
                        accountWorkspaces,
                        workspaceRoots,
                        workspaces,
                        provisioning,
                        connections,
                        namespaces,
                        repositories));
        lenient().when(accountWorkspaces.allows("acme")).thenReturn(true);
        lenient()
                .when(accountWorkspaces.create(anyString(), any(), anyString(), any(), any()))
                .thenReturn(WORKSPACE);
        lenient().when(repositories.organizationId(PROVIDER, ACCOUNT)).thenReturn(Optional.of(ORGANIZATION));
        lenient().when(gitHubInstallations.gitHubProviderId()).thenReturn(PROVIDER);
        lenient().when(appTokens.appId()).thenReturn(APP);
        lenient()
                .when(gitHubInstallations.hold(eq(INSTALLATION), eq(ACCOUNT), any()))
                .thenReturn(true);
    }

    @Test
    void shouldLookNoFurtherWhenTheOrganizationIsFiltered() {
        when(accountWorkspaces.allows("acme")).thenReturn(false);

        assertThat(report(GitHubAccountType.ORGANIZATION)).isEqualTo(new Reported(true, null));

        verify(gitHubInstallations).recordFiltered(INSTALLATION, ACCOUNT, "acme", GitHubAccountType.ORGANIZATION);
        verifyNoInteractions(provisioning, repositories, connector, connections, workspaces);
    }

    @Test
    void shouldChangeNothingWhenTheReportNamesNoLogin() {
        var unnamed =
                new InstallationData(INSTALLATION, ACCOUNT, null, GitHubAccountType.ORGANIZATION, null, List.of());

        assertThat(binding.report(unnamed, null)).isEqualTo(new Reported(false, null));

        verifyNoInteractions(gitHubInstallations, provisioning, repositories, connector, connections, workspaces);
    }

    @Test
    void shouldBindNothingWhenGitHubSuspendsTheReportedInstallation() {
        binding.reportSuspended(installation(GitHubAccountType.ORGANIZATION));

        verifyNoInteractions(gitHubInstallations, provisioning, repositories, connector, connections, workspaces);
    }

    @Test
    void shouldRecordTheFilterWhenGitHubSuspendsAnInstallationOfAFilteredOrganization() {
        when(accountWorkspaces.allows("acme")).thenReturn(false);

        binding.reportSuspended(installation(GitHubAccountType.ORGANIZATION));

        verify(gitHubInstallations).recordFiltered(INSTALLATION, ACCOUNT, "acme", GitHubAccountType.ORGANIZATION);
        verifyNoInteractions(provisioning, repositories, connector, connections, workspaces);
    }

    /**
     * An erasure takes the copy fence and then the person's identity, so the copy fence comes first (#6190). The
     * installation comes before every workspace and connection row, and the record of the binding after the connection.
     */
    @ParameterizedTest
    @EnumSource(GitHubAccountType.class)
    void shouldHoldTheInstallationBeforeTheWorkspaceAndTheConnectionBeforeTheRepositories(
            GitHubAccountType accountType) {
        var repository = new FirstRepository(9001L, "acme/hello", "hello", false, Instant.EPOCH);
        var installation = new InstallationData(INSTALLATION, ACCOUNT, "acme", accountType, null, List.of(repository));

        assertThat(binding.report(installation, RepositorySelection.SELECTED))
                .isEqualTo(new Reported(false, WORKSPACE));

        var order = inOrder(
                copies,
                gitHubInstallations,
                connections,
                namespaces,
                accountWorkspaces,
                workspaceRoots,
                provisioning,
                repositories);
        order.verify(copies).holdForCapture();
        order.verify(gitHubInstallations).hold(INSTALLATION, ACCOUNT, accountType);
        order.verify(connections).findInstallationWorkspaceId(INSTALLATION);
        order.verify(namespaces).holdBeforeConnection();
        boolean organization = accountType == GitHubAccountType.ORGANIZATION;
        if (organization) order.verify(accountWorkspaces).lockForOrganization(ORGANIZATION);
        order.verify(accountWorkspaces)
                .create(
                        "acme",
                        organization ? AccountType.ORG : AccountType.USER,
                        "install-" + INSTALLATION + "-acme",
                        null,
                        organization ? null : new PersonIdentity(PROVIDER, Long.toString(ACCOUNT), null));
        order.verify(accountWorkspaces).renameAccount(WORKSPACE, "acme");
        order.verify(workspaceRoots).selectRepositories(WORKSPACE, RepositorySelection.SELECTED);
        verifyBound(order.verify(provisioning));
        order.verify(repositories).follow(eq(INSTALLATION), any(), eq(WORKSPACE), eq(true), eq(List.of(repository)));
        order.verify(gitHubInstallations).recordBound(INSTALLATION, ACCOUNT, accountType, WORKSPACE);
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "none",
            value = {"all, ALL", "Selected, SELECTED", "unknown, none", "none, none"})
    void shouldTakeOverOnlyASelectionThatItKnowsFromTheListOfGitHub(
            @Nullable String listed, @Nullable RepositorySelection stored) {
        binding.reportListed(installation(GitHubAccountType.ORGANIZATION), listed);

        if (stored == null) verify(workspaceRoots, never()).selectRepositories(anyLong(), any());
        else verify(workspaceRoots).selectRepositories(WORKSPACE, stored);
        verifyBound(verify(provisioning));
    }

    @Test
    void shouldNotAskForAnOrganizationWhenThePersonalAccountHasNoWorkspace() {
        report(GitHubAccountType.USER);

        verify(accountWorkspaces, never()).lockForOrganization(anyLong());
        verifyBound(verify(provisioning));
    }

    @Test
    void shouldLeaveAPurgedWorkspaceWhenItsInstallationIsReportedAgain() {
        known("PURGED");

        assertThat(report(GitHubAccountType.ORGANIZATION).workspaceId()).isNull();

        verifyNoInteractions(provisioning, repositories, connector);
        assertNothingRecorded();
    }

    @Test
    void shouldOnlyRecordTheBindingWhenTheConnectionWaitsForAPerson() {
        known("ACTIVE");
        when(gitHubInstallations.awaitsPerson(WORKSPACE, INSTALLATION)).thenReturn(true);

        assertThat(report(GitHubAccountType.ORGANIZATION).workspaceId()).isNull();

        verify(gitHubInstallations).recordBound(INSTALLATION, ACCOUNT, GitHubAccountType.ORGANIZATION, WORKSPACE);
        verifyNoInteractions(provisioning, repositories, connector);
    }

    @Test
    void shouldLeaveNoRequestWhenTheWorkspaceOfTheOrganizationIsPurged() {
        when(accountWorkspaces.lockForOrganization(ORGANIZATION))
                .thenReturn(Optional.of(new State(WORKSPACE, true, false, false)));

        assertThat(report(GitHubAccountType.ORGANIZATION).workspaceId()).isNull();

        verify(accountWorkspaces, never()).create(anyString(), any(), anyString(), any(), any());
        verifyNoInteractions(connector);
        assertNothingRecorded();
    }

    /** Also when the workspace reads GitHub with a token: after the deletion, nothing else reports the installation. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveTheInstallationWaitingWhileTheWorkspaceOfTheOrganizationIsBeingDeleted(boolean token) {
        when(accountWorkspaces.lockForOrganization(ORGANIZATION))
                .thenReturn(Optional.of(new State(WORKSPACE, false, false, true)));
        if (token) readsWithAToken();

        assertThat(report(GitHubAccountType.ORGANIZATION).workspaceId()).isNull();

        verify(accountWorkspaces, never()).create(anyString(), any(), anyString(), any(), any());
        assertNothingBound();
        verify(gitHubInstallations).recordPending(INSTALLATION, ACCOUNT, "acme", GitHubAccountType.ORGANIZATION);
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
        when(accountWorkspaces.findForOrganization(ORGANIZATION))
                .thenReturn(hasWorkspace ? Optional.of(new State(WORKSPACE, false, false, false)) : Optional.empty());
        if (token) readsWithAToken();
        when(accountWorkspaces.allows("acme")).thenReturn(allowed);

        assertThat(binding.foresee(ACCOUNT, "acme", GitHubAccountType.ORGANIZATION))
                .isEqualTo(new GitHubInstallationBinding.Outlook(expected, hasWorkspace));
        verify(accountWorkspaces, never()).lockForOrganization(anyLong());
    }

    /** Under each policy: the deletion comes first, and an adoption before its end is refused. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldForeseeTheDeletionOfTheOrganizationsWorkspaceUnderEachPolicy(boolean policyAsks) {
        lenient().when(gitHubInstallations.requiresApproval()).thenReturn(policyAsks);
        when(accountWorkspaces.findForOrganization(ORGANIZATION))
                .thenReturn(Optional.of(new State(WORKSPACE, false, false, true)));

        assertThat(binding.foresee(ACCOUNT, "acme", GitHubAccountType.ORGANIZATION))
                .isEqualTo(new GitHubInstallationBinding.Outlook(GitHubInstallationWait.DELETION, false));
    }

    @Test
    void shouldReturnTheWorkspaceUnchangedWhenItReadsGitHubWithAToken() {
        when(accountWorkspaces.lockForOrganization(ORGANIZATION))
                .thenReturn(Optional.of(new State(WORKSPACE, false, false, false)));
        readsWithAToken();

        assertThat(report(GitHubAccountType.ORGANIZATION).workspaceId()).isEqualTo(WORKSPACE);

        verify(accountWorkspaces, never()).create(anyString(), any(), anyString(), any(), any());
        assertNothingBound();
        assertNothingRecorded();
    }

    @Test
    void shouldBindTheWorkspaceOfTheOrganizationWhenApprovalIsNeededForANewOne() {
        lenient().when(gitHubInstallations.requiresApproval()).thenReturn(true);
        when(accountWorkspaces.lockForOrganization(ORGANIZATION))
                .thenReturn(Optional.of(new State(WORKSPACE, false, false, false)));

        assertThat(report(GitHubAccountType.ORGANIZATION).workspaceId()).isEqualTo(WORKSPACE);

        verifyBound(verify(provisioning));
        verify(gitHubInstallations, never()).recordPending(anyLong(), any(), anyString(), any());
    }

    @Test
    void shouldBindTheEarlierWorkspaceOfAPersonalAccountWhenApprovalIsNeededForANewOne() {
        lenient().when(gitHubInstallations.requiresApproval()).thenReturn(true);
        when(gitHubInstallations.lockWorkspaceOfPerson(ACCOUNT)).thenReturn(Optional.of(WORKSPACE));

        assertThat(report(GitHubAccountType.USER).workspaceId()).isEqualTo(WORKSPACE);

        verify(gitHubInstallations).reopen(WORKSPACE);
        verifyBound(verify(provisioning));
        verify(gitHubInstallations).recordBound(INSTALLATION, ACCOUNT, GitHubAccountType.USER, WORKSPACE);
    }

    @Test
    void shouldReopenNoWorkspaceWhenTheInstallationIsDeclinedOrItsPersonIsErased() {
        lenient().when(gitHubInstallations.lockWorkspaceOfPerson(ACCOUNT)).thenReturn(Optional.of(WORKSPACE));
        when(gitHubInstallations.isDecided(INSTALLATION)).thenReturn(true);
        assertThat(report(GitHubAccountType.USER).workspaceId()).isNull();
        assertNothingBound();

        // An erased person's installation gets a new workspace instead of the earlier one.
        when(gitHubInstallations.isDecided(INSTALLATION)).thenReturn(false);
        when(gitHubInstallations.hold(INSTALLATION, ACCOUNT, GitHubAccountType.USER))
                .thenReturn(false);
        report(GitHubAccountType.USER);
        verify(accountWorkspaces).create(eq("acme"), eq(AccountType.USER), anyString(), any(), any());

        verify(gitHubInstallations, never()).lockWorkspaceOfPerson(anyLong());
        verify(gitHubInstallations, never()).reopen(anyLong());
    }

    @Test
    void shouldLeaveNoRequestWhenTheInstallationIsDecided() {
        when(gitHubInstallations.isDecided(INSTALLATION)).thenReturn(true);
        lenient().when(gitHubInstallations.requiresApproval()).thenReturn(true);

        assertThat(report(GitHubAccountType.ORGANIZATION).workspaceId()).isNull();

        verify(accountWorkspaces, never()).create(anyString(), any(), anyString(), any(), any());
        assertNothingBound();
        assertNothingRecorded();
    }

    @Test
    void shouldOnlyRecordARequestWhenANewWorkspaceNeedsApproval() {
        when(gitHubInstallations.requiresApproval()).thenReturn(true);

        assertThat(report(GitHubAccountType.ORGANIZATION).workspaceId()).isNull();

        assertOnlyRequested();
    }

    @Test
    void shouldOnlyRecordARequestWhileSomeoneIsConnectingAWorkspace() {
        when(gitHubInstallations.isSomeoneConnecting()).thenReturn(true);

        assertThat(report(GitHubAccountType.ORGANIZATION).workspaceId()).isNull();

        assertOnlyRequested();
    }

    @Test
    void shouldOnlyRecordARequestWhenAnAdminDisconnectedTheWorkspaceOfTheAccount() {
        when(gitHubInstallations.belongsToDisconnectedWorkspace(ACCOUNT, GitHubAccountType.ORGANIZATION))
                .thenReturn(true);

        assertThat(report(GitHubAccountType.ORGANIZATION).workspaceId()).isNull();

        assertOnlyRequested();
    }

    @Test
    void shouldRecordNothingWhenTheReportDoesNotSayWhoseAccountItIs() {
        var installation =
                new InstallationData(INSTALLATION, null, "acme", GitHubAccountType.ORGANIZATION, null, List.of());

        assertThat(binding.report(installation, null).workspaceId()).isNull();

        assertNothingBound();
        assertNothingRecorded();
    }

    @Test
    void shouldCreateTheWorkspaceForTheAdminWhoAdoptsADeclinedInstallation() {
        lenient().when(gitHubInstallations.isDecided(INSTALLATION)).thenReturn(true);
        lenient().when(gitHubInstallations.requiresApproval()).thenReturn(true);

        assertThat(binding.adopt(installation(GitHubAccountType.ORGANIZATION), RepositorySelection.ALL, 4L))
                .contains(WORKSPACE);

        verify(accountWorkspaces).create(eq("acme"), eq(AccountType.ORG), anyString(), eq(4L), any());
        verify(gitHubInstallations).recordBound(INSTALLATION, ACCOUNT, GitHubAccountType.ORGANIZATION, WORKSPACE);
    }

    /** The failure leaves the transaction, so it takes the new name of the workspace back. */
    @Test
    void shouldFailWhenAnAdminDisconnectsBetweenTheCheckAndTheBind() {
        known("ACTIVE");
        doThrow(new IllegalStateException("Only a person can connect"))
                .when(provisioning)
                .withInstallation(anyLong(), any(), any(), anyString());

        assertThatThrownBy(() -> report(GitHubAccountType.ORGANIZATION)).isInstanceOf(IllegalStateException.class);

        assertNothingRecorded();
    }

    /** The webhook takes the installation and then the workspace, so a person's connection does the same. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNameTheWorkspaceBeforeTheConnectionRowAndRecordTheBindingLastWhenAPersonConnects(boolean recordable) {
        var installation = installation(GitHubAccountType.ORGANIZATION);
        when(gitHubInstallations.hold(INSTALLATION, ACCOUNT, GitHubAccountType.ORGANIZATION))
                .thenReturn(recordable);
        Supplier<String> connection = mock();
        when(connection.get()).thenReturn("stored");

        assertThat(binding.connect(
                        new VerifiedInstallation(installation, RepositorySelection.ALL), WORKSPACE, connection))
                .isEqualTo("stored");

        var order = inOrder(
                gitHubInstallations,
                workspaces,
                connections,
                accountWorkspaces,
                workspaceRoots,
                connection,
                repositories);
        order.verify(gitHubInstallations).hold(INSTALLATION, ACCOUNT, GitHubAccountType.ORGANIZATION);
        order.verify(workspaces).findStateForUpdate(WORKSPACE);
        order.verify(connections).findAll(WORKSPACE, IntegrationKind.GITHUB);
        order.verify(accountWorkspaces).renameAccount(WORKSPACE, "acme");
        order.verify(workspaceRoots).selectRepositories(WORKSPACE, RepositorySelection.ALL);
        order.verify(connection).get();
        order.verify(repositories).follow(eq(INSTALLATION), any(), eq(WORKSPACE), eq(false), eq(List.of()));
        order.verify(gitHubInstallations, times(recordable ? 1 : 0))
                .recordBound(INSTALLATION, ACCOUNT, GitHubAccountType.ORGANIZATION, WORKSPACE);
    }

    /** The erasure can have missed the workspace, so each way to bind an erased person's account leaves it to the purge. */
    @Test
    void shouldLeaveTheLoginToThePurgeWhenTheAccountBelongsToAnErasedPerson() {
        when(gitHubInstallations.hold(INSTALLATION, ACCOUNT, GitHubAccountType.USER))
                .thenReturn(false);
        report(GitHubAccountType.USER);

        var order = inOrder(provisioning, connector);
        verifyBound(order.verify(provisioning));
        order.verify(connector).leaveLoginToPurge(WORKSPACE);
        assertNothingRecorded();
    }

    @Test
    void shouldLeaveTheLoginToThePurgeWhenAnErasedPersonsConnectionWaitsForAPerson() {
        known("ACTIVE");
        when(gitHubInstallations.hold(INSTALLATION, ACCOUNT, GitHubAccountType.USER))
                .thenReturn(false);
        when(gitHubInstallations.awaitsPerson(WORKSPACE, INSTALLATION)).thenReturn(true);

        report(GitHubAccountType.USER);

        verify(connector).leaveLoginToPurge(WORKSPACE);
    }

    @Test
    void shouldLeaveTheLoginToThePurgeAfterTheConnectionRowWhenAPersonConnectsAnErasedPersonsAccount() {
        when(gitHubInstallations.hold(INSTALLATION, ACCOUNT, GitHubAccountType.USER))
                .thenReturn(false);
        Supplier<String> connection = mock();
        when(connection.get()).thenReturn("stored");

        binding.connect(
                new VerifiedInstallation(installation(GitHubAccountType.USER), RepositorySelection.ALL),
                WORKSPACE,
                connection);

        var order = inOrder(connection, connector);
        order.verify(connection).get();
        order.verify(connector).leaveLoginToPurge(WORKSPACE);
    }

    @Test
    void shouldLeaveNothingToThePurgeWhenTheReportDoesNotNameTheAccountById() {
        known("ACTIVE");

        binding.report(new InstallationData(INSTALLATION, null, "acme", GitHubAccountType.USER, null, List.of()), null);

        verifyBound(verify(provisioning));
        verify(connector, never()).leaveLoginToPurge(anyLong());
    }

    /** An installation that no active connection uses closes nothing: an admin disconnected it, or a newer one is there. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldHoldTheInstallationAndTheWorkspaceBeforeTheConnectionEndsAndCloseOnlyAWorkspaceThatUsedIt(boolean used) {
        known("ACTIVE");
        when(uninstalls.record(eq(WORKSPACE), any(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(used);

        binding.end(INSTALLATION);

        var order = inOrder(gitHubInstallations, workspaces, uninstalls, accountWorkspaces);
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
        order.verify(accountWorkspaces, times(used ? 1 : 0)).close(WORKSPACE);
        order.verify(gitHubInstallations).forgetUnadopted(INSTALLATION);
    }

    /** The purge ended the connection. The organization is stored also when no workspace takes the selection. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldGiveTheReportedSelectionOnlyToTheWorkspaceThatUsesTheInstallation(boolean uses) {
        known(uses ? "ACTIVE" : "PURGED");
        if (uses) activeConnectionOf(INSTALLATION);

        binding.reportSelection(installation(GitHubAccountType.ORGANIZATION), "all");

        verify(workspaceRoots, times(uses ? 1 : 0)).selectRepositories(WORKSPACE, RepositorySelection.ALL);
        verify(repositories).follow(eq(INSTALLATION), any(), isNull(), eq(false), eq(List.of()));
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

    private Reported report(GitHubAccountType accountType) {
        return binding.report(installation(accountType), RepositorySelection.SELECTED);
    }

    private static InstallationData installation(GitHubAccountType accountType) {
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

    /** The workspace of the organization reads GitHub with a stored token. */
    private void readsWithAToken() {
        lenient()
                .when(connections.findActive(WORKSPACE, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(new StoredConnection(
                        WORKSPACE,
                        new ConnectionFencingToken(CONNECTION, IntegrationKind.GITHUB, 1L, 1L),
                        true,
                        new GitHubPatConfig(null),
                        true,
                        null)));
    }

    private static void verifyBound(ConnectionProvisioning provisioning) {
        provisioning.withInstallation(
                WORKSPACE, new GitHubAppConfig(INSTALLATION, APP, null), "acme", "install-bind-" + INSTALLATION);
    }

    private static WorkspaceState stateOf(String status) {
        return new WorkspaceState(WORKSPACE, "acme", status, "ACTIVE".equals(status));
    }

    private void assertOnlyRequested() {
        verify(gitHubInstallations).recordPending(INSTALLATION, ACCOUNT, "acme", GitHubAccountType.ORGANIZATION);
        verify(gitHubInstallations, never()).recordBound(anyLong(), any(), any(), anyLong());
        verify(accountWorkspaces, never()).create(anyString(), any(), anyString(), any(), any());
        assertNothingBound();
    }

    private void assertNothingBound() {
        verify(provisioning, never()).withInstallation(anyLong(), any(), any(), anyString());
    }

    private void assertNothingRecorded() {
        verify(gitHubInstallations, never()).recordBound(anyLong(), any(), any(), anyLong());
        verify(gitHubInstallations, never()).recordPending(anyLong(), any(), anyString(), any());
    }
}
