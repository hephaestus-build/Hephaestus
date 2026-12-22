package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAdminService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAdminService.InlineConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** From the token of the admin to the stored connection. Only the answers of GitLab are fakes. */
class GitLabReconnectIntegrationTest extends BaseIntegrationTest {
    private static final String SERVER = "https://gitlab.example.test";

    @Autowired
    private ConnectionAdminService admin;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private GitLabConnectionRepository groups;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Test
    void shouldReconnectTheSameConnectionWhenItsKeyNamesTheGroup() {
        var workspace = workspace();
        long first = disconnected(workspace, 41L);
        long second = disconnected(workspace, 42L);

        var result = reconnect(workspace, 41L);

        assertThat(result.created()).isFalse();
        assertThat(result.connection().getId()).isEqualTo(first);
        var stored =
                connections.findByIdAndWorkspaceId(first, workspace.getId()).orElseThrow();
        assertThat(stored.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(stored.getInstanceKey()).isEqualTo(SERVER + ":41");
        assertThat(connections
                        .findByIdAndWorkspaceId(second, workspace.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(IntegrationState.UNINSTALLED);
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
                .isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(connections.findByWorkspaceId(mine.getId())).isEmpty();
    }

    private Workspace workspace() {
        return workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("reconnect-" + UUID.randomUUID()));
    }

    private long disconnected(Workspace workspace, long group) {
        var connection = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, SERVER + ":" + group, new GitLabConfig(SERVER, group, null));
        connection.setCredentials(new BearerToken("synthetic-credential", null), converter);
        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        return connections.saveAndFlush(connection).getId();
    }

    private InlineConnection reconnect(Workspace workspace, long groupOfTheToken) {
        var accounts = mock(WorkspaceProviderAccounts.class);
        when(accounts.providerAccount(workspace.getId()))
                .thenReturn(Optional.of(new WorkspaceProviderAccounts.ProviderAccount("group", null)));
        var instance = mock(GitLabWorkspaceInstance.class);
        when(instance.require(null)).thenReturn(SERVER);
        var preflight = mock(GitLabPreflightService.class);
        when(preflight.resolveAccountId("fresh", SERVER, "group")).thenReturn(groupOfTheToken);
        var initiation = new GitLabConnectionStrategy(groups, accounts, instance, preflight)
                .initiate(new InitiateRequest(workspace.getId(), IntegrationKind.GITLAB, null, "fresh", 3L));
        return admin.createInlineConnection(workspace.getId(), IntegrationKind.GITLAB, initiation, null);
    }
}
