package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "hephaestus.integration.github.app.id=" + GitHubInboundDeliveryIntegrationTest.APP)
class GitHubInboundDeliveryIntegrationTest extends InboundDeliveryContract {
    /** A delivery reaches only the installation of this app. */
    static final long APP = 1;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Value("${hephaestus.integration.github.webhook-secret}")
    private String presentKey;

    @Value("${hephaestus.integration.github.webhook-secret-previous}")
    private String retiredKey;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IdentityProviderRepository providers;

    @Override
    IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    Connection connection(Workspace workspace) {
        long installation = Objects.requireNonNull(workspace.getId());
        var source = connections.saveAndFlush(installation(workspace, installation));
        monitors.saveAndFlush(connectedRepository(
                workspace, Objects.requireNonNull(source.getId()), workspace.getAccountLogin() + "/app", installation));
        return source;
    }

    private Connection installation(Workspace workspace, long id) {
        return connection(workspace, new GitHubAppConfig(id, APP, ServerAddress.of("https://github.com")));
    }

    @Override
    String handledEvent() {
        return "issues";
    }

    @Override
    Map<String, String> unhandledEvents() {
        return Map.of("workflow_job", "workflow_job", "future_event", "other");
    }

    @Override
    String presentKey() {
        return presentKey;
    }

    @Override
    String retiredKey() {
        return retiredKey;
    }

    @Override
    Delivery delivery(Connection connection, String event, String id, String key) {
        return signed(key, event, id, """
                {"action":"opened","installation":{"id":%s},"repository":{"name":"app","owner":{"login":"%s"}},"private":"%s"}
                """.formatted(
                        connection.getProviderAccountId(), workspace(connection).getAccountLogin(), id));
    }

    @Override
    Change change(Connection connection) {
        String owner = Objects.requireNonNull(workspace(connection).getAccountLogin());
        long nativeId = Long.parseLong(Objects.requireNonNull(connection.getProviderAccountId()));
        var repository = new Repository();
        repository.setServerId(Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId()));
        repository.setNativeId(nativeId);
        repository.setName("app");
        repository.setNameWithOwner(owner + "/app");
        repository.setHtmlUrl("https://github.com/" + owner + "/app");
        repository.setVisibility(Repository.Visibility.PRIVATE);
        return new MilestoneChange(
                jdbc,
                MilestoneChange.GITHUB,
                repositories.saveAndFlush(repository).getId(),
                (title, updatedAt, id) -> signed(presentKey, "milestone", id, """
                        {"action":"edited","installation":{"id":%d},
                         "repository":{"id":%d,"name":"app","full_name":"%s/app","owner":{"login":"%s"},"private":true},
                         "milestone":{"id":801,"number":1,"title":"%s","state":"open",
                          "created_at":"2026-01-01T00:00:00Z","updated_at":"%s",
                          "html_url":"https://github.com/%s/app/milestone/1","open_issues":0,"closed_issues":0}}
                        """.formatted(
                                nativeId, nativeId, owner, owner, title, updatedAt, owner)));
    }

    private Delivery signed(String key, String event, String id, String body) {
        return new Delivery(
                "/webhooks/github",
                Map.of(
                        "X-GitHub-Event",
                        event,
                        "X-GitHub-Delivery",
                        id,
                        signatureHeader(),
                        "sha256=" + hmac(key, body)),
                body);
    }

    @Override
    String signatureHeader() {
        return "X-Hub-Signature-256";
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE,DISCONNECTED", "DISCONNECTED,ACTIVE"})
    void shouldFollowTheInstallationInTheSignedBodyWhenAHeaderNamesAnother(
            ConnectionState signedState, ConnectionState headerState) {
        var connection = connect(signedState);
        long other = Long.parseLong(Objects.requireNonNull(connection.getProviderAccountId())) + 1_000_000;
        var named = installation(workspace(connection), other);
        ConnectionFixtures.reachState(named, headerState);
        connections.saveAndFlush(named);
        var signed = delivery(connection, handledEvent(), UUID.randomUUID().toString());
        var headers = new LinkedHashMap<>(signed.headers());
        // Only the signed body names the installation. A header of the sender must not.
        headers.put("Hephaestus-GitHub-Installation-Id", Long.toString(other));

        assertThat(post(new Delivery(signed.path(), headers, signed.body()))).isEqualTo(HttpStatus.ACCEPTED);

        assertThat(storedPayloads(connection))
                .isEqualTo(signedState == ConnectionState.ACTIVE ? List.of(signed.body()) : List.of());
    }

    @Test
    void shouldRefuseAWorkEventThatIsRetaggedAsAnInstallationEvent() {
        var connection = connect(ConnectionState.ACTIVE);
        String id = UUID.randomUUID().toString();
        double before = rejected("invalid-event-route");

        assertThat(post(delivery(connection, "installation", id))).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(rejected("invalid-event-route")).isEqualTo(before + 1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE delivery_key = ?", Integer.class, "github-" + id))
                .isZero();
    }
}
