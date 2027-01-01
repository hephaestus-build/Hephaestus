package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTokenStateDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class SlackStoredTokenCheckIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String TOKEN = "xoxb-scopes-test";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private SlackOAuthClient slackOAuthClient;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    private Workspace workspace;

    @BeforeEach
    void setUp() {
        reset(slackOAuthClient);
        ProviderUser owner = persistUser("slack-scopes-owner-" + System.nanoTime());
        workspace = createWorkspace(
                "slack-scopes-" + System.nanoTime(), "Slack Scopes Test", "slack-scopes-org", AccountType.ORG, owner);
    }

    @AfterEach
    void resetSlackOAuthClient() {
        reset(slackOAuthClient);
    }

    @Test
    @WithAdminUser
    void shouldNameEachRequestedScopeThatTheTokenLacksWhenAnAdminAsks() {
        ensureAdminMembership(workspace);
        long connection = connectSlack();
        Set<String> granted = new HashSet<>(SlackConnectionStrategy.DEFAULT_SCOPES);
        granted.remove("im:history");
        granted.remove("chat:write");
        granted.add("commands");
        when(slackOAuthClient.grantedScopes(anyString(), eq(TOKEN))).thenReturn(granted);

        var state = tokenState(connection)
                .expectStatus()
                .isOk()
                .expectBody(ConnectionTokenStateDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(state)
                .isEqualTo(
                        new ConnectionTokenStateDTO(true, List.of("chat:write", "im:history"), null, null, null, null));
    }

    @Test
    @WithAdminUser
    void shouldSayThatSlackRefusesTheTokenAndKeepTheProblem() {
        ensureAdminMembership(workspace);
        long connection = connectSlack();
        when(slackOAuthClient.grantedScopes(anyString(), eq(TOKEN))).thenThrow(new SlackOAuthException("invalid_auth"));

        var state = tokenState(connection)
                .expectStatus()
                .isOk()
                .expectBody(ConnectionTokenStateDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(state).isEqualTo(new ConnectionTokenStateDTO(false, null, null, null, null, null));
        assertThat(connections.findActive(workspace.getId(), IntegrationKind.SLACK))
                .get()
                .satisfies(stored -> assertThat(ConnectionFixtures.problemsOf(stored))
                        .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED));
    }

    @Test
    @WithAdminUser
    void shouldNotCallTheTokenRefusedWhenSlackNamesNoScopes() {
        ensureAdminMembership(workspace);
        long connection = connectSlack();
        when(slackOAuthClient.grantedScopes(anyString(), eq(TOKEN)))
                .thenThrow(new SlackOAuthException("scopes_not_reported"));

        tokenState(connection)
                .expectStatus()
                .isEqualTo(502)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Slack did not say which permissions this token has, so Hephaestus cannot show its state."
                        + " Try again in a moment.");
        assertThat(connections.findActive(workspace.getId(), IntegrationKind.SLACK))
                .get()
                .satisfies(stored ->
                        assertThat(ConnectionFixtures.problemsOf(stored)).isEmpty());
    }

    @Test
    @WithAdminUser
    void shouldFindNoTokenOfAConnectionOfAnotherWorkspace() {
        ensureAdminMembership(workspace);
        connectSlack();
        var other = createWorkspace(
                "slack-token-" + System.nanoTime(),
                "Slack Token Other",
                "slack-token-other",
                AccountType.ORG,
                persistUser("slack-token-other-" + System.nanoTime()));

        tokenState(connectSlack(other)).expectStatus().isNotFound().expectBody(Void.class);

        verify(slackOAuthClient, never()).grantedScopes(anyString(), anyString());
    }

    @Test
    @WithMentorUser
    void shouldRefuseAMemberWhoIsNotAnAdmin() {
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.MEMBER);
        long connection = connectSlack();

        tokenState(connection).expectStatus().isForbidden().expectBody(Void.class);

        verify(slackOAuthClient, never()).grantedScopes(anyString(), anyString());
    }

    private long connectSlack() {
        return connectSlack(workspace);
    }

    private long connectSlack(Workspace workspace) {
        String team = "T" + System.nanoTime();
        Connection connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig(team, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken(TOKEN, null), credentialConverter);
        return Objects.requireNonNull(connections.saveAndFlush(connection).getId());
    }

    private WebTestClient.ResponseSpec tokenState(long connection) {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}/token", workspace.getWorkspaceSlug(), connection)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }
}
