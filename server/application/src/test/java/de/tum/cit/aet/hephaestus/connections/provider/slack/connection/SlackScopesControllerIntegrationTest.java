package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@TestPropertySource(
        properties = {
            "hephaestus.integration.slack.enabled=true",
            "hephaestus.integration.slack.signing-secret=test-signing-secret",
        })
class SlackScopesControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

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
        User owner = persistUser("slack-scopes-owner-" + System.nanoTime());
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
        connectSlack();
        Set<String> granted = new HashSet<>(SlackConnectionStrategy.DEFAULT_SCOPES);
        granted.remove("im:history");
        granted.remove("chat:write");
        granted.add("commands");
        when(slackOAuthClient.grantedScopes(anyString(), eq(TOKEN))).thenReturn(granted);

        SlackScopesDTO scopes = getScopes()
                .expectStatus()
                .isOk()
                .expectBody(SlackScopesDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(scopes).isNotNull();
        assertThat(scopes.missingScopes()).containsExactly("chat:write", "im:history");
    }

    @Test
    @WithAdminUser
    void shouldAnswerWithAProblemWhenSlackRefusesTheToken() {
        ensureAdminMembership(workspace);
        connectSlack();
        when(slackOAuthClient.grantedScopes(anyString(), eq(TOKEN))).thenThrow(new SlackOAuthException("invalid_auth"));

        getScopes()
                .expectStatus()
                .isEqualTo(412)
                .expectBody()
                .jsonPath("$.title")
                .isEqualTo("Slack did not complete the request")
                .jsonPath("$.detail")
                .isEqualTo("Reconnect Slack for this workspace, then try again.")
                .jsonPath("$.slackError")
                .isEqualTo("invalid_auth");
        assertThat(connections.findActive(workspace.getId(), IntegrationKind.SLACK))
                .get()
                .satisfies(connection -> assertThat(ConnectionFixtures.problemsOf(connection))
                        .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED));
    }

    @Test
    @WithAdminUser
    void shouldAnswerWithAProblemWithoutAskingSlackWhenTheWorkspaceHasNoSlackToken() {
        ensureAdminMembership(workspace);

        getScopes()
                .expectStatus()
                .isEqualTo(412)
                .expectBody()
                .jsonPath("$.slackError")
                .isEqualTo("no_active_slack_connection");

        verify(slackOAuthClient, never()).grantedScopes(anyString(), anyString());
    }

    @Test
    @WithMentorUser
    void shouldRefuseAMemberWhoIsNotAnAdmin() {
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.MEMBER);
        connectSlack();

        getScopes().expectStatus().isForbidden().expectBody(Void.class);

        verify(slackOAuthClient, never()).grantedScopes(anyString(), anyString());
    }

    private void connectSlack() {
        String team = "T" + System.nanoTime();
        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(team, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken(TOKEN, null), credentialConverter);
        connections.saveAndFlush(connection);
    }

    private WebTestClient.ResponseSpec getScopes() {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/slack/scopes", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }
}
