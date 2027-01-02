package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * #6172: the instance admin's remedy erases the namespace of a purged personal workspace that an erasure completed
 * before left behind. It changes only the workspace and the GitHub or GitLab connections that the admin names, and a
 * failed check changes nothing.
 */
class ErasedNamespaceRemedyIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String URI = "/admin/person-data/erased-namespaces";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ErasedNamespaces namespaces;

    @Autowired
    private ConnectionProvisioning connect;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private long adminId;

    @BeforeEach
    void anInstanceAdmin() {
        connections = fixtureSql.asWorkspaceCaller(connections);
        connect = fixtureSql.asWorkspaceCaller(connect);
        adminId =
                Objects.requireNonNull(persistInstanceAdmin("Person data admin").getId());
    }

    private record Mixed(long workspace, long named, long unnamed, long slack, long outline) {}

    private Mixed mixedWorkspace(String slug, boolean purged) {
        return mixedWorkspace(slug, purged, AccountType.USER);
    }

    private Mixed mixedWorkspace(String slug, boolean purged, AccountType type) {
        var workspace = WorkspaceTestFixtures.activeWorkspace(slug);
        workspace.setAccountLogin("legacy-login");
        workspace.setAccountType(type);
        workspace = workspaces.saveAndFlush(workspace);
        long named =
                connection(new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(1L, null)));
        long unnamed =
                connection(new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(2L, null)));
        long slack = connection(
                ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T1", null, null, "Team", null)));
        long outline = connection(new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://docs.example.test", slug + "-outline")));
        long id = Objects.requireNonNull(workspace.getId());
        if (purged) jdbc.update("UPDATE workspace SET status='PURGED' WHERE id=?", id);
        return new Mixed(id, named, unnamed, slack, outline);
    }

    private long connection(Connection connection) {
        connection.setDisplayName("legacy-login");
        return Objects.requireNonNull(connections.saveAndFlush(connection).getId());
    }

    private Map<String, @Nullable Object> workspace(long id) {
        return jdbc.queryForMap(
                "SELECT slug, account_login, namespace_erased_at IS NOT NULL AS erased FROM workspace WHERE id=?", id);
    }

    private @Nullable String name(long connection) {
        return jdbc.queryForObject("SELECT display_name FROM connection WHERE id=?", String.class, connection);
    }

    @Test
    void shouldEraseOnlyTheNamedScmConnectionsOfAMixedWorkspace() {
        var mixed = mixedWorkspace("remedy-mixed", true);

        int erased = namespaces.eraseConfirmed(adminId, mixed.workspace(), List.of(mixed.named(), mixed.named()));

        assertThat(erased).as("a repeated id counts once").isOne();
        assertThat(workspace(mixed.workspace()))
                .containsEntry("slug", "erased-" + mixed.workspace())
                .containsEntry("account_login", "erased-" + mixed.workspace())
                .containsEntry("erased", true);
        assertThat(name(mixed.named())).isEqualTo("Erased connection");
        assertThat(List.of(name(mixed.unnamed()), name(mixed.slack()), name(mixed.outline())))
                .as("a connection that the admin did not name keeps its name")
                .containsOnly("legacy-login");
        assertThat(facts(mixed.workspace()))
                .as("one fact names the erased connection once, and never the login")
                .containsExactly(
                        "{\"workspaceId\": %d, \"connectionIds\": [%d]}".formatted(mixed.workspace(), mixed.named()));
    }

    private List<String> facts(long workspace) {
        return jdbc
                .queryForList(
                        "SELECT refs::text FROM privacy_journal WHERE kind = 'NAMESPACE_ERASED' AND refs->>'workspaceId' = ?",
                        String.class,
                        Long.toString(workspace))
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    @Test
    void shouldChangeNothingWhenANamedConnectionIsNotAnScmConnectionOfTheWorkspace() {
        var mixed = mixedWorkspace("remedy-refused", true);

        assertThatThrownBy(() ->
                        namespaces.eraseConfirmed(adminId, mixed.workspace(), List.of(mixed.named(), mixed.slack())))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");

        assertThat(workspace(mixed.workspace()))
                .containsEntry("account_login", "legacy-login")
                .containsEntry("erased", false);
        assertThat(name(mixed.named())).isEqualTo("legacy-login");
        assertThat(facts(mixed.workspace())).isEmpty();
    }

    @Test
    void shouldRefuseAWorkspaceThatIsNotPurged() {
        var mixed = mixedWorkspace("remedy-live", false);

        assertThatThrownBy(() -> namespaces.eraseConfirmed(adminId, mixed.workspace(), List.of(mixed.named())))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");

        assertThat(workspace(mixed.workspace())).containsEntry("account_login", "legacy-login");
        assertThat(name(mixed.named())).isEqualTo("legacy-login");
    }

    @Test
    void shouldRefuseAnOrganizationsWorkspaceAnErasedOneAndAConnectionOfAnotherWorkspace() {
        var organization = mixedWorkspace("remedy-organization", true, AccountType.ORG);
        var erased = mixedWorkspace("remedy-erased", true);
        var other = mixedWorkspace("remedy-other", true);
        namespaces.eraseConfirmed(adminId, erased.workspace(), List.of(erased.named()));

        for (var refused : List.of(
                new long[] {organization.workspace(), organization.named()},
                new long[] {erased.workspace(), erased.unnamed()},
                new long[] {other.workspace(), organization.named()})) {
            assertThatThrownBy(() -> namespaces.eraseConfirmed(adminId, refused[0], List.of(refused[1])))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("409");
        }

        assertThat(workspace(organization.workspace())).containsEntry("account_login", "legacy-login");
        assertThat(workspace(other.workspace())).containsEntry("account_login", "legacy-login");
        assertThat(List.of(name(organization.named()), name(erased.unnamed()), name(other.named())))
                .containsOnly("legacy-login");
    }

    /** #6184: a group stored as personal could be selected before its type was corrected. */
    @Test
    void shouldKeepTheNamespaceOfAnOrganizationThatAnEarlierStepSelected() {
        var selected = mixedWorkspace("selected-organization", true, AccountType.ORG);
        var live = mixedWorkspace("live-organization", false, AccountType.ORG);
        var pending = mixedWorkspace("pending-organization", true, AccountType.ORG);
        jdbc.update(
                "INSERT INTO workspace_namespace_erasure_connection(connection_id,workspace_id,created_at)"
                        + " VALUES (?,?,now())",
                pending.named(),
                pending.workspace());

        Long erased = transactions.execute(status -> {
            connect.leaveLoginToPurge(live.workspace(), IntegrationKind.GITHUB);
            namespaces.erasePending(pending.workspace());
            return namespaces.eraseSelected(new TreeMap<>(
                    Map.of(selected.workspace(), List.of(selected.named()), live.workspace(), List.of(live.named()))));
        });

        assertThat(erased).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM workspace w WHERE w.id = ? AND (w.namespace_erasure_pending_at IS NOT NULL"
                                + " OR EXISTS (SELECT 1 FROM workspace_namespace_erasure_connection p"
                                + " WHERE p.workspace_id = w.id))",
                        Long.class,
                        live.workspace()))
                .as("a live organization must not wait for an erasure at its purge")
                .isZero();
        for (var organization : List.of(selected, live, pending)) {
            assertThat(workspace(organization.workspace()))
                    .containsEntry("account_login", "legacy-login")
                    .containsEntry("erased", false);
            assertThat(name(organization.named())).isEqualTo("legacy-login");
        }
    }

    @Test
    void shouldRefuseAWorkspaceWithAGitLabGroupConnection() {
        var mixed = mixedWorkspace("remedy-gitlab", true);
        var gitlab = new Connection(
                mixed.workspace(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.example.test", 42L, null));
        long group = connection(gitlab);

        assertThatThrownBy(() -> namespaces.eraseConfirmed(adminId, mixed.workspace(), List.of(group)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");

        assertThat(workspace(mixed.workspace())).containsEntry("account_login", "legacy-login");
        assertThat(name(group)).isEqualTo("legacy-login");
    }

    @Test
    void shouldLetOnlyAnInstanceAdminEraseAndRecordOneEvent() {
        var mixed = mixedWorkspace("remedy-endpoint", true);
        long memberId = Objects.requireNonNull(persistAccount("Plain member").getId());
        String body = "{\"workspaceId\":" + mixed.workspace() + ",\"connectionIds\":[" + mixed.named() + "]}";

        // The sign-in check answers before the operation, so the specification names no 401 for it.
        webTestClient
                .mutate()
                .filters(List::clear)
                .build()
                .post()
                .uri(URI)
                .headers(TestAuthUtils.withCsrf(TestAuthUtils.fetchCsrfToken(webTestClient)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        post("mock-jwt-member-" + memberId, body).expectStatus().isForbidden().expectBody(Void.class);
        for (String incomplete : List.of(
                "{\"workspaceId\":" + mixed.workspace() + "}",
                "{\"workspaceId\":" + mixed.workspace() + ",\"connectionIds\":[null]}")) {
            post("mock-jwt-admin-" + adminId, incomplete)
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }
        assertThat(workspace(mixed.workspace())).containsEntry("account_login", "legacy-login");

        post("mock-jwt-admin-" + adminId, body)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.erasedConnections")
                .isEqualTo(1);
        post("mock-jwt-admin-" + adminId, body).expectStatus().isEqualTo(409).expectBody(Void.class);

        assertThat(workspace(mixed.workspace())).containsEntry("account_login", "erased-" + mixed.workspace());
        assertThat(jdbc.queryForList(
                        "SELECT workspace_id, details FROM auth_event WHERE event_type = 'PERSON_DATA_NAMESPACE_REMEDIED'"
                                + " AND acting_account_id = ? AND result = 'SUCCESS'",
                        adminId))
                .as("one event names the workspace and only the count, never the login")
                .singleElement()
                .satisfies(event -> {
                    assertThat(((Number) Objects.requireNonNull(event.get("workspace_id"))).longValue())
                            .isEqualTo(mixed.workspace());
                    assertThat(String.valueOf(event.get("details"))).isEqualTo("{\"erasedConnections\":1}");
                });
    }

    private WebTestClient.ResponseSpec post(String token, String body) {
        return webTestClient
                .post()
                .uri(URI)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }
}
