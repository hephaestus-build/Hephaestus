package de.tum.cit.aet.hephaestus.connections.scm.github.installation;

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
import de.tum.cit.aet.hephaestus.connections.api.ConnectWorkspace;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.RepositorySnapshot;
import de.tum.cit.aet.hephaestus.connections.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption.GitHubInstallationRequestStatus;
import de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption.GitHubInstallationRequests;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** GitHub reports an installation on an organization. The workspace, the connection and the record are one change. */
class GitHubInstallationBindingIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private GitHubAppTokenService appTokens;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private GitHubInstallationRequests requests;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private WorkspaceSummaryQuery workspaceSummaries;

    @Autowired
    private ConnectWorkspace connect;

    @Autowired
    private InstallationConnector connector;

    @Autowired
    private WorkspaceScopeFilter scopeFilter;

    @Autowired
    private ProvisioningListener work;

    @Autowired
    private OrganizationService organizations;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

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
        assertThat(status()).contains(GitHubInstallationRequestStatus.ADOPTED);
    }

    @Test
    void shouldKeepTheConnectionAndTheNameOfAWorkspaceThatReadsGitHubWithAToken() {
        var workspace = WorkspaceTestFixtures.activeWorkspace("token-" + accountId);
        workspace.setOrganizationId(
                organizations.upsertIdentity(accountId, login, providerId).getId());
        workspace = workspaces.saveAndFlush(workspace);
        connect.withToken(
                workspace.getId(),
                "pat",
                new ConnectionConfig.GitHubPatConfig(workspace.getAccountLogin(), null, Set.of()),
                Objects.requireNonNull(workspace.getAccountLogin()),
                "fixture-token",
                "create-" + accountId);

        var reported = binding.report(installation(repository("first")), RepositorySelection.SELECTED);

        assertThat(reported.workspaceId()).isEqualTo(workspace.getId());
        assertThat(connections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .map(Connection::getInstanceKey)
                .contains("pat");
        assertThat(workspaces.findById(workspace.getId()))
                .map(Workspace::getAccountLogin)
                .contains(workspace.getAccountLogin());
        assertThat(workspaces.findByInstallationId(installationId)).isEmpty();
        assertThat(status()).isEmpty();
    }

    /** Everyone may create a workspace here, so no instance admin has to decide. */
    @Test
    void shouldLeaveNoRequestForAFilteredInstallationWhenNoApprovalIsNeeded() {
        requests.recordFiltered(installationId, accountId, login, AccountType.ORGANIZATION);

        assertThat(status()).isEmpty();
    }

    @Test
    void shouldLeaveNoWorkspaceConnectionOrRecordWhenTheRepositoriesCannotBeAdded() {
        var failing = mock(ProvisioningListener.class, delegatesTo(work));
        doThrow(new IllegalStateException("fixture")).when(failing).onRepositoriesAdded(anyLong(), any());
        var failingBinding = new GitHubInstallationBinding(
                appTokens, copies, requests, workspaceLocks, workspaceSummaries, connector, scopeFilter, failing);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                        failingBinding.report(installation(repository("first")), RepositorySelection.SELECTED)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("fixture");

        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM connection WHERE kind = 'GITHUB' AND instance_key = ?",
                        Integer.class,
                        Long.toString(installationId)))
                .isZero();
        assertThat(status()).isEmpty();
    }

    private Optional<GitHubInstallationRequestStatus> status() {
        return Objects.requireNonNull(transactions.execute(status -> requests.status(installationId)));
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
