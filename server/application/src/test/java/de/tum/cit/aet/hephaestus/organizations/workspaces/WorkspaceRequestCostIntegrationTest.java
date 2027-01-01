package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The statements that every workspace request costs before its handler runs. Three of them come from the mock JWT
 * decoder of the test context; in production, the decoder makes one admission read instead.
 */
class WorkspaceRequestCostIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private ConnectionRepository connections;

    @Test
    @WithAdminUser
    void shouldReadWorkspaceDetailsWithinTheRequestBudget() {
        var workspace = listWorkspace(persistUser("admin"), 0);
        var source = connections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();

        var request = requests.measure(
                webTestClient,
                client -> client.get()
                        .uri("/workspaces/{workspaceSlug}", workspace.getWorkspaceSlug())
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(WorkspaceDTO.class)
                        .value(value -> {
                            assertThat(value.id()).isEqualTo(workspace.getId());
                            assertThat(value.ownActivitySources())
                                    .containsExactly(source.getId().toString());
                        }));

        // One of them finds the organization of the host.
        assertThat(reads(request)).hasSizeLessThanOrEqualTo(9);
        assertThat(plans.fullScans(request.sql())).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldKeepWorkspaceListRequestCostBoundedAsMembershipsGrow() {
        ProviderUser owner = persistUser("admin");
        var ids = new ArrayList<Long>();
        for (int index = 0; index < 2; index++) {
            var workspace = listWorkspace(owner, index);
            ids.add(workspace.getId());
        }
        var small = requests.measure(
                webTestClient,
                client -> client.get()
                        .uri("/workspaces")
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBodyList(WorkspaceListItemDTO.class)
                        .value(values -> assertThat(values)
                                .extracting(WorkspaceListItemDTO::id)
                                .containsExactlyElementsOf(ids)));
        for (int index = 2; index < 8; index++)
            ids.add(listWorkspace(owner, index).getId());

        var larger = requests.measure(
                webTestClient,
                client -> client.get()
                        .uri("/workspaces")
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBodyList(WorkspaceListItemDTO.class)
                        .value(values -> assertThat(values)
                                .extracting(WorkspaceListItemDTO::id)
                                .containsExactlyElementsOf(ids)));

        assertThat(larger.statements()).isEqualTo(small.statements());
        assertThat(reads(larger)).hasSizeLessThanOrEqualTo(7);
        assertThat(plans.fullScans(small.sql())).isEmpty();
        assertThat(plans.fullScans(larger.sql())).isEmpty();
    }

    /** The statements without the one that binds each transaction to its organization. */
    private static List<String> reads(SqlStatementCounter.Measurement<?> request) {
        return request.sql().stream()
                .filter(sql -> !sql.contains("'hephaestus.organization_id'"))
                .toList();
    }

    private Workspace listWorkspace(ProviderUser owner, int index) {
        String slug = "list-cost-%02d".formatted(index);
        var workspace = createWorkspace(slug, "List cost %02d".formatted(index), slug, AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        long installation = workspace.getId() + 20000;
        var connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installation, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        return workspace;
    }

    @Test
    @WithAdminUser
    void shouldResolveTheWorkspaceInSevenStatementsWhenTheHandlerReadsNothing() {
        ProviderUser owner = persistUser("admin");
        Workspace workspace = createWorkspace("request-cost", "Request Cost", "request-cost", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        var request = requests.measure(
                webTestClient,
                client -> client.get()
                        .uri("/workspaces/{workspaceSlug}/scoped-test/echo", workspace.getWorkspaceSlug())
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(Void.class));

        assertThat(reads(request)).hasSizeLessThanOrEqualTo(7);
        assertThat(plans.fullScans(request.sql())).isEmpty();
    }

    @Test
    void shouldFindTheFullScanWhenAQueryLeavesOutThePartialIndexPredicate() {
        String withoutPredicate = "SELECT account_id FROM identity WHERE identifier = ?";

        assertThat(plans.fullScans(List.of(withoutPredicate)))
                .extracting(QueryPlans.FullScan::table)
                .containsExactly("identity");
        assertThat(plans.fullScans(List.of(withoutPredicate + " AND disabled_at IS NULL")))
                .isEmpty();
    }
}
