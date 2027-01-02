package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.CheckedConnect;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAdminService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAdminService.InlineConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAuditRows;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRows;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** From the token of the admin to the stored connection. Only the answers of GitLab are fakes. */
class GitLabReconnectIntegrationTest extends BaseIntegrationTest {
    private static final String SERVER = "https://gitlab.example.test";

    @Autowired
    private ConnectionAdminService admin;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private StoredConnectionQuery storedConnections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldReconnectTheSameConnectionOfTheGroup() {
        var workspace = workspace();
        long first = disconnected(workspace, 41L);
        long second = disconnected(workspace, 42L);

        var result = reconnect(workspace, 41L);

        assertThat(result.created()).isFalse();
        assertThat(result.connection().getId()).isEqualTo(first);
        var stored =
                connections.findByIdAndWorkspaceId(first, workspace.getId()).orElseThrow();
        assertThat(stored.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(stored.getProviderAccountId()).isEqualTo("41");
        // The group was renamed after the disconnect.
        assertThat(workspaces.findById(workspace.getId()).orElseThrow().getAccountLogin())
                .isEqualTo(workspace.getAccountLogin());
        assertThat(stored.getDisplayName()).isEqualTo("renamed-group");
        var root = Objects.requireNonNull(stored.getRoot());
        assertThat(root.nativeId()).isEqualTo(41L);
        assertThat(root.path()).isEqualTo("renamed-group");
        assertThat(connections
                        .findByIdAndWorkspaceId(second, workspace.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connections.findByWorkspaceId(workspace.getId())).hasSize(2);
    }

    @Test
    void shouldNotReconnectAGroupThatAnotherConnectionReads() {
        var workspace = workspace();
        long ended = disconnected(workspace, 41L);
        var active = new Connection(workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(SERVER, 41L, null));
        active.setCredentials(new BearerToken("other-credential", null), converter);
        ConnectionFixtures.reachState(active, ConnectionState.ACTIVE);
        connections.saveAndFlush(active);

        assertThatThrownBy(() -> reconnect(workspace, 41L))
                .hasMessageContaining("This workspace already has a connection to this GitLab account.");

        assertThat(connections
                        .findByIdAndWorkspaceId(ended, workspace.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
    }

    @Test
    void shouldNotFindTheDisconnectedConnectionOfAnotherWorkspace() {
        var other = workspace();
        long foreign = disconnected(other, 41L);
        var mine = workspace();

        assertThatThrownBy(() -> reconnect(mine, 41L))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageStartingWith("This workspace has no disconnected GitLab connection.");

        assertThat(connections
                        .findByIdAndWorkspaceId(foreign, other.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connections.findByWorkspaceId(mine.getId())).isEmpty();
    }

    /** GitLab answers before the write, so the role is asked again with the write, behind a role change. */
    @Test
    void shouldConnectNothingWhenTheAdminLosesTheRoleDuringTheRequest() throws Exception {
        var workspace = workspace();
        long id = disconnected(workspace, 41L);
        byte[] token = connections
                .findByIdAndWorkspaceId(id, workspace.getId())
                .orElseThrow()
                .getCredentialsEncrypted();
        long account = admin(workspace);
        var checked = checked(workspace, 41L);
        var demotion = HeldTransaction.holdIn(
                transactions, jdbc, () -> MembershipRows.demote(jdbc, workspace.getId(), account));

        var reconnect = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> admin.createInlineConnection(workspace.getId(), IntegrationKind.GITLAB, checked, account)));
        demotion.commitAfter(reconnect);

        assertThat(reconnect)
                .failsWithin(Duration.ofSeconds(20))
                .withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(AccessForbiddenException.class);
        var stored = connections.findByIdAndWorkspaceId(id, workspace.getId()).orElseThrow();
        assertThat(stored.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(stored.getCredentialsEncrypted()).isNotEmpty().isEqualTo(token);
        assertThat(ConnectionAuditRows.of(jdbc, workspace.getId(), id, "INITIATE"))
                .isEmpty();
    }

    private Workspace workspace() {
        return workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("reconnect-" + UUID.randomUUID()));
    }

    private long disconnected(Workspace workspace, long group) {
        var connection =
                new Connection(workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(SERVER, group, null));
        connection.setCredentials(new BearerToken("synthetic-credential", null), converter);
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        return connections.saveAndFlush(connection).getId();
    }

    private long admin(Workspace workspace) {
        long account = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("GitLab admin")).getId());
        memberships.createMembership(workspace, account, WorkspaceRole.ADMIN);
        return account;
    }

    private InlineConnection reconnect(Workspace workspace, long groupOfTheToken) {
        return admin.createInlineConnection(
                workspace.getId(), IntegrationKind.GITLAB, checked(workspace, groupOfTheToken), admin(workspace));
    }

    /** What the check of the token at GitLab gives. */
    private CheckedConnect checked(Workspace workspace, long groupOfTheToken) {
        var instance = mock(GitLabServers.class);
        when(instance.find(SERVER)).thenReturn(Optional.of(SERVER));
        var reached = new GitLabConnectionStrategy(storedConnections, instance)
                        .initiate(new InitiateRequest(workspace.getId(), IntegrationKind.GITLAB, null, "fresh", 3L))
                        .candidates()
                        .stream()
                        .filter(candidate -> Long.toString(groupOfTheToken)
                                .equals(candidate.question().accountId()))
                        .findFirst()
                        .orElseThrow();
        return new CheckedConnect.ReconnectSource(
                new BearerToken("fresh", null),
                reached.connectionId(),
                new TokenCheck.Account("renamed-group", AccountType.ORG),
                new GitLabConfig(SERVER, groupOfTheToken, null));
    }
}
