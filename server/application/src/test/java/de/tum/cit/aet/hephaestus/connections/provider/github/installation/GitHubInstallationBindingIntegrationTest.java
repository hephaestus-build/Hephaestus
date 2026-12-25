package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.RepositorySnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** GitHub reports an installation on an organization. The workspace, the connection and the record are one change. */
@ResourceLock(
        value = "github.connect.attempts",
        mode = ResourceAccessMode.READ) // An open one holds every installation back.
class GitHubInstallationBindingIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private GitHubAppTokenService appTokens;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private GitHubInstallations installations;

    @Autowired
    private WorkspaceSummaryQuery workspaceSummaries;

    @Autowired
    private WorkspaceProviderAccounts accounts;

    @Autowired
    private ConnectionProvisioning connect;

    @Autowired
    private InstallationConnector connector;

    @Autowired
    private WorkspaceScopeFilter scopeFilter;

    @Autowired
    private WorkspaceSetup work;

    @Autowired
    private OrganizationService organizations;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private InstallationConnections installationConnections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private StoredConnectionQuery storedConnections;

    @Autowired
    private ProviderUninstalls uninstalls;

    @Autowired
    private ConnectionProblemRecorder recorder;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private final long installationId = newId();
    private final long accountId = newId();
    private final String login = "binding-" + accountId;
    private long providerId;

    @BeforeEach
    void setUp() {
        // An attempt that an earlier test left open would hold a new installation back.
        jdbc.update("DELETE FROM oauth_state_nonce WHERE kind = 'GITHUB'");
        providerId = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(identityProviders).getId());
    }

    @Test
    void shouldMonitorTheSelectedRepositoriesAfterOneReportOfANewInstallation() {
        var first = repository("first");
        var second = repository("second");

        var reported = binding.report(installation(first, second), RepositorySelection.SELECTED);

        assertThat(jdbc.queryForList(
                        "SELECT name_with_owner FROM repository_to_monitor WHERE workspace_id = ?",
                        String.class,
                        reported.workspaceId()))
                .containsExactlyInAnyOrder(first.nameWithOwner(), second.nameWithOwner());
        assertThat(status()).contains(GitHubInstallationStatus.ADOPTED);
    }

    @Test
    void shouldKeepTheConnectionAndTheNameOfAWorkspaceThatReadsGitHubWithAToken() {
        var workspace = WorkspaceTestFixtures.activeWorkspace("token-" + accountId);
        workspace.setOrganizationId(
                organizations.upsertIdentity(accountId, login, providerId).getId());
        workspace = workspaces.saveAndFlush(workspace);
        connect.withToken(
                workspace.getId(),
                new GitHubPatConfig(null),
                Objects.requireNonNull(workspace.getAccountLogin()),
                "fixture-token",
                "create-" + accountId);

        var reported = binding.report(installation(repository("first")), RepositorySelection.SELECTED);

        assertThat(reported.workspaceId()).isEqualTo(workspace.getId());
        assertThat(connections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .map(Connection::getConfig)
                .containsInstanceOf(GitHubPatConfig.class);
        assertThat(workspaces.findById(workspace.getId()))
                .map(Workspace::getAccountLogin)
                .contains(workspace.getAccountLogin());
        assertThat(installationConnections.findWorkspaceId(installationId)).isEmpty();
        assertThat(status()).isEmpty();
    }

    /** Everyone may create a workspace here, so no instance admin has to decide. */
    @Test
    void shouldLeaveNoRequestForAFilteredInstallationWhenNoApprovalIsNeeded() {
        installations.recordFiltered(installationId, accountId, login, AccountType.ORGANIZATION);

        assertThat(status()).isEmpty();
    }

    @Test
    void shouldLeaveNoWorkspaceConnectionOrRecordWhenTheRepositoriesCannotBeAdded() {
        var failing = mock(WorkspaceSetup.class, delegatesTo(work));
        doThrow(new IllegalStateException("fixture")).when(failing).addRepositories(anyLong(), any());
        var failingBinding = new GitHubInstallationBinding(
                appTokens,
                copies,
                installations,
                workspaceSummaries,
                accounts,
                connector,
                scopeFilter,
                storedConnections,
                uninstalls,
                recorder,
                failing);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                        failingBinding.report(installation(repository("first")), RepositorySelection.SELECTED)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("fixture");

        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM connection WHERE github_installation_id = ?",
                        Integer.class,
                        installationId))
                .isZero();
        assertThat(status()).isEmpty();
    }

    private Optional<GitHubInstallationStatus> status() {
        return Objects.requireNonNull(transactions.execute(status -> installations.status(installationId)));
    }

    private InstallationData installation(RepositorySnapshot... repositories) {
        return new InstallationData(
                installationId, accountId, login, AccountType.ORGANIZATION, null, List.of(repositories));
    }

    private RepositorySnapshot repository(String name) {
        return new RepositorySnapshot(newId(), login + "/" + name, name, false, Instant.now());
    }

    private static long newId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE);
    }
}
