package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.CheckedConnect;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAdminService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAdminService.InlineConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAuditRows;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRows;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Duration;
import java.util.Objects;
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
    private WorkspaceRoots roots;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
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
                .isEqualTo("renamed-group");
        assertThat(connections
                        .findByIdAndWorkspaceId(second, workspace.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connections.findByWorkspaceId(workspace.getId())).hasSize(2);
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

        var reconnect = CompletableFuture.supplyAsync(
                () -> admin.createInlineConnection(workspace.getId(), IntegrationKind.GITLAB, checked, account),
                Thread::startVirtualThread);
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

    private final String token = Unique.name("fresh");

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
        var instance = mock(ConfiguredGitLabInstance.class);
        when(instance.require(null)).thenReturn(SERVER);
        var reached = new GitLabConnectionStrategy(storedConnections, roots, instance)
                        .initiate(new InitiateRequest(workspace.getId(), IntegrationKind.GITLAB, null, token, 3L))
                        .candidates()
                        .stream()
                        .filter(candidate -> Long.toString(groupOfTheToken)
                                .equals(candidate.question().accountId()))
                        .findFirst()
                        .orElseThrow();
        return new CheckedConnect.ReconnectSource(
                new BearerToken(token, null),
                reached.connectionId(),
                "renamed-group",
                new GitLabConfig(SERVER, groupOfTheToken, null));
    }
}
