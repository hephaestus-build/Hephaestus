package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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

    @Test
    @WithAdminUser
    void shouldReadOneAndTwentyConnectionsOfTheWorkspaceWithTheSameQueriesAndNoSecret() {
        User owner = persistUser("admin");
        Workspace mine = createWorkspace("list-mine", "List mine", "list-mine", AccountType.ORG, owner);
        ensureAdminMembership(mine);
        Workspace other = createWorkspace("list-other", "List other", "list-other", AccountType.ORG, owner);
        ensureAdminMembership(other);
        connection(other, "T-other", IntegrationState.ACTIVE);
        var ids = new ArrayList<Long>();
        ids.add(connection(mine, "T-0", IntegrationState.ACTIVE));

        var one = list(mine, ids);
        for (int index = 1; index < 20; index++) ids.add(connection(mine, "T-" + index, IntegrationState.UNINSTALLED));
        var twenty = list(mine, ids);

        assertThat(twenty.statements()).isEqualTo(one.statements());
        List<String> reads = twenty.sql().stream()
                .filter(sql -> sql.contains("from connection "))
                .toList();
        assertThat(reads)
                .singleElement()
                .asString()
                .as("the credential is only compared with null, and only the type is read from the settings")
                .doesNotContainPattern("credentials_encrypted(?! is null)")
                .doesNotContainPattern("(?<!jsonb_extract_path_text\\()\\b\\w+\\.config\\b");
        assertThat(plans.fullScans(reads)).isEmpty();
        assertThat(plans.indexScans(reads)).singleElement().satisfies(scan -> {
            assertThat(scan.index()).isEqualTo("uq_connection");
            assertThat(scan.condition()).contains("workspace_id");
        });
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
                        .expectBodyList(ConnectionSummaryDTO.class)
                        .value(values -> assertThat(values)
                                .extracting(ConnectionSummaryDTO::id)
                                .containsExactlyElementsOf(expected)));
    }

    private long connection(Workspace workspace, String team, IntegrationState state) {
        var connection = new Connection(
                workspace.getId(),
                IntegrationKind.SLACK,
                team,
                new ConnectionConfig.SlackConfig(team, team, null, Set.of()));
        connection.setCredentials(new BearerToken("synthetic", null), converter);
        ConnectionFixtures.reachState(connection, state);
        return connections.saveAndFlush(connection).getId();
    }
}
