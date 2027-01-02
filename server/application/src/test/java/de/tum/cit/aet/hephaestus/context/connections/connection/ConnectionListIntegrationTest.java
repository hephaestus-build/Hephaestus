package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

/** What the list of connections reads: one query of its own workspace, without a credential or the settings. */
class ConnectionListIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter converter;

    /** Each call of this test binds the workspace that it names, as its request or job does. */
    @BeforeEach
    void bindEachCall() {
        connections = fixtureSql.asWorkspaceCaller(connections);
    }

    @Test
    @WithAdminUser
    void shouldReadOneAndTwentyConnectionsOfTheWorkspaceWithTheSameQueriesAndNoSecret() {
        ProviderUser owner = persistUser("admin");
        Workspace mine = createWorkspace("list-mine", "List mine", "list-mine", AccountType.ORG, owner);
        ensureAdminMembership(mine);
        Workspace other = createWorkspace("list-other", "List other", "list-other", AccountType.ORG, owner);
        ensureAdminMembership(other);
        connection(other, "T-other", ConnectionState.ACTIVE);
        var ids = new ArrayList<Long>();
        ids.add(connection(mine, "T-0", ConnectionState.ACTIVE));

        var one = list(mine, ids);
        for (int index = 1; index < 20; index++) ids.add(connection(mine, "T-" + index, ConnectionState.DISCONNECTED));
        var twenty = list(mine, ids);

        assertThat(twenty.statements()).isEqualTo(one.statements());
        List<String> reads = twenty.sql().stream()
                .filter(sql -> sql.contains("from connection "))
                .toList();
        assertThat(reads)
                .singleElement()
                .asString()
                .as("the credential is only compared with null")
                .doesNotContainPattern("credentials_encrypted(?! is null)");
        assertThat(plans.fullScans(reads)).isEmpty();
        // Two unique indexes hold the workspace. On a table this small, the planner can take either one.
        // The row policy reads the workspaces of the organization in a second scan.
        assertThat(plans.indexScans(reads))
                .filteredOn(scan -> !scan.condition().contains("hephaestus.organization_id"))
                .singleElement()
                .satisfies(scan -> assertThat(scan.condition()).contains("workspace_id"));
    }

    private SqlStatementCounter.Measurement<?> list(Workspace workspace, List<Long> expected) {
        return requests.measure(
                webTestClient,
                client -> client.get()
                        .uri("/workspaces/{workspaceSlug}/connections", workspace.getWorkspaceSlug())
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBodyList(ConnectionDetailDTO.class)
                        .value(values -> assertThat(values)
                                .extracting(ConnectionDetailDTO::id)
                                .containsExactlyElementsOf(expected)));
    }

    private long connection(Workspace workspace, String team, ConnectionState state) {
        var connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig(team, team, null));
        connection.setCredentials(new BearerToken("synthetic", null), converter);
        ConnectionFixtures.reachState(connection, state);
        return connections.saveAndFlush(connection).getId();
    }
}
