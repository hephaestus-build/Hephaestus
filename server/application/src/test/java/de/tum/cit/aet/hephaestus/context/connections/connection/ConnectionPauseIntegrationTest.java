package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** An admin pauses a connection, sees since when and by whom, and resumes it. */
class ConnectionPauseIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient web;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private SyncConnections pauses;

    @Autowired
    private ItemReaders readers;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate rows;

    @Test
    @WithAdminUser
    void shouldHoldTheConnectionUntilTheResumeAndRecordBoth() {
        var mine = workspace("pause-mine");
        long id = connection(mine, "T-mine", ConnectionState.ACTIVE);

        assertThat(read(mine, id).noActionReason()).isNotEqualTo(IntegrationNoActionReason.PAUSED);
        assertThat(readable(mine)).contains(id);
        ask(HttpMethod.PUT, mine, id, HttpStatus.NO_CONTENT);
        var first = read(mine, id);
        ask(HttpMethod.PUT, mine, id, HttpStatus.NO_CONTENT);

        assertThat(first.pause()).isNotNull();
        assertThat(first.pause().by()).isNotBlank();
        assertThat(first.noActionReason()).isEqualTo(IntegrationNoActionReason.PAUSED);
        assertThat(read(mine, id).pause())
                .as("a second pause keeps the first date")
                .isEqualTo(first.pause());
        assertThat(pauses.paused(mine.getId(), id)).isTrue();
        assertThat(readable(mine))
                .as("no review and no answer in a conversation reads through it")
                .doesNotContain(id);

        ask(HttpMethod.DELETE, mine, id, HttpStatus.NO_CONTENT);
        ask(HttpMethod.DELETE, mine, id, HttpStatus.NO_CONTENT);

        assertThat(read(mine, id).pause()).isNull();
        assertThat(pauses.paused(mine.getId(), id)).isFalse();
        assertThat(readable(mine)).contains(id);
        assertThat(rows.queryForList(
                        "SELECT event_type FROM connection_audit WHERE connection_id = ? AND actor_account_id IS NOT NULL"
                                + " ORDER BY id",
                        String.class,
                        id))
                .containsExactly("PAUSE", "RESUME");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB", "SLACK", "OUTLINE", "FIGMA"})
    @WithAdminUser
    void shouldAskOnceForWhatThePauseMissedInEveryTool(IntegrationKind kind) {
        var mine = workspace("pause-" + kind.path());
        long id = toolConnection(mine, kind);
        events.clear();

        ask(HttpMethod.PUT, mine, id, HttpStatus.NO_CONTENT);
        assertThat(pauses.paused(mine.getId(), id)).isTrue();
        assertThat(pauses.suspended(mine.getId(), id))
                .as("only the provider can hold a removal")
                .isFalse();
        assertThat(restored(id)).isEmpty();

        ask(HttpMethod.DELETE, mine, id, HttpStatus.NO_CONTENT);
        ask(HttpMethod.DELETE, mine, id, HttpStatus.NO_CONTENT);

        assertThat(pauses.paused(mine.getId(), id)).isFalse();
        assertThat(restored(id)).singleElement().satisfies(event -> {
            assertThat(event.initial()).isFalse();
            assertThat(event.readAfter())
                    .as("the sync reads what the pause missed")
                    .isNotNull();
        });
    }

    @Test
    @WithAdminUser
    void shouldEndThePauseWithTheConnection() {
        var mine = workspace("pause-ends");
        long id = connection(mine, "T-ends", ConnectionState.ACTIVE);
        ask(HttpMethod.PUT, mine, id, HttpStatus.NO_CONTENT);

        var ended = connections.findById(id).orElseThrow();
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);

        assertThat(pauses.paused(mine.getId(), id)).isFalse();
        assertThat(read(mine, id).pause()).isNull();
    }

    @Test
    @WithAdminUser
    void shouldRefuseAConnectionOfAnotherWorkspaceAndOneThatEnded() {
        var mine = workspace("pause-own");
        var other = workspace("pause-other");
        long foreign = connection(other, "T-foreign", ConnectionState.ACTIVE);
        long ended = connection(mine, "T-ended", ConnectionState.DISCONNECTED);

        ask(HttpMethod.PUT, mine, foreign, HttpStatus.NOT_FOUND);
        ask(HttpMethod.PUT, mine, ended, HttpStatus.CONFLICT);

        assertThat(pauses.paused(other.getId(), foreign)).isFalse();
    }

    private Workspace workspace(String slug) {
        var workspace = createWorkspace(slug, slug, slug, AccountType.ORG, persistUser("owner-" + slug));
        ensureAdminMembership(workspace);
        return workspace;
    }

    private void ask(HttpMethod method, Workspace workspace, long id, HttpStatus expected) {
        web.method(method)
                .uri("/workspaces/{slug}/connections/{id}/pause", workspace.getWorkspaceSlug(), id)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(expected)
                .expectBody(Void.class);
    }

    private ConnectionDetailDTO read(Workspace workspace, long id) {
        var body = web.get()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), id)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(ConnectionDetailDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(body).isNotNull();
        return body;
    }

    private List<ConnectionAccessRestoredEvent> restored(long connectionId) {
        return events.of(
                ConnectionAccessRestoredEvent.class, ConnectionAccessRestoredEvent::connectionId, connectionId);
    }

    private Set<Long> readable(Workspace workspace) {
        return OrganizationJobs.workspace(workspace.getId())
                .call(() -> readers.active(workspace.getId()).keySet());
    }

    private long toolConnection(Workspace workspace, IntegrationKind kind) {
        if (kind.equals(IntegrationKind.SLACK)) return connection(workspace, "T-tool", ConnectionState.ACTIVE);
        if (kind.equals(IntegrationKind.OUTLINE))
            return store(
                    ConnectionFixtures.outline(workspace.getId(), "https://outline.example.org", "team"),
                    ConnectionState.ACTIVE);
        boolean figma = kind.equals(IntegrationKind.FIGMA);
        String server = "https://" + kind.name().toLowerCase(Locale.ROOT) + ".example.org";
        String config = figma
                ? "{\"mode\":\"FIGMA\",\"providerAccountId\":\"writer\",\"folders\":false}"
                : "{\"mode\":\"" + (kind.equals(IntegrationKind.GITHUB) ? "GITHUB_PAT" : "GITLAB") + "\"}";
        return Objects.requireNonNull(rows.queryForObject(
                """
                INSERT INTO connection
                    (workspace_id, kind, credentials_associated_data, state, config, origin, server_url, gitlab_group_id)
                VALUES (?, ?, ?, 'ACTIVE', ?::jsonb, ?, ?, ?) RETURNING id
                """,
                Long.class,
                workspace.getId(),
                kind.name(),
                UUID.randomUUID().toString(),
                config,
                figma ? "https://www.figma.com" : server,
                figma ? null : server,
                kind.equals(IntegrationKind.GITLAB) ? 41L : null));
    }

    private long connection(Workspace workspace, String team, ConnectionState state) {
        return store(ConnectionFixtures.slack(workspace.getId(), team), state);
    }

    private long store(Connection connection, ConnectionState state) {
        connection.setCredentials(new BearerToken("synthetic", null), converter);
        ConnectionFixtures.reachState(connection, state);
        return connections.saveAndFlush(connection).getId();
    }
}
