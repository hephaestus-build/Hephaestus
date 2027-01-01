package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.SignedJWT;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabServers;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabProofFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookSecretToken;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.text.ParseException;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;

class GitLabInboundDeliveryIntegrationTest extends InboundDeliveryContract {
    private static final long GROUP = 42L;
    private static final String OTHER_SERVER = "https://gitlab.example.org";

    @Autowired
    private GitLabWebhookSecretToken routes;

    @Value("${hephaestus.connections.webhook.signing-key}")
    private String presentKey;

    @Autowired
    private GitLabServers gitLabServers;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ConnectedProjectRepository connected;

    @Override
    IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    Connection connection(Workspace workspace) {
        return connection(workspace, gitLabServers.require(null));
    }

    private Connection connection(Workspace workspace, String origin) {
        var connection = connection(workspace, new GitLabConfig(origin, GROUP, null));
        ConnectionFixtures.confirmRoot(
                connection,
                new Connection.Root(GROUP, AccountType.ORG, Objects.requireNonNull(workspace.getAccountLogin()), null));
        return connection;
    }

    @Override
    WebhookSet hooks() {
        return ConnectionWebhookFixtures.groupHook(41L, null);
    }

    @Override
    String handledEvent() {
        return "push";
    }

    @Override
    Map<String, String> unhandledEvents() {
        return Map.of("tag_push", "tag_push");
    }

    @Override
    String presentKey() {
        return presentKey;
    }

    @Override
    String retiredKey() {
        return "test-retired-routing-key-not-real-0123456789";
    }

    @Override
    Delivery delivery(Connection connection, String event, String id, String key) {
        return signed(key, connection, "tag_push".equals(event) ? "Tag Push Hook" : "Push Hook", id, """
                {"object_kind":"%s","private":"%s"}
                """.formatted(
                        event, id));
    }

    @Override
    Change change(Connection connection) {
        var workspace = workspace(connection);
        long nativeId = Objects.requireNonNull(workspace.getId());
        String path = workspace.getAccountLogin() + "/app";
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, serverUrl(connection))
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITLAB, serverUrl(connection))));
        connected.saveAndFlush(ConnectedProjectFixtures.connected(
                nativeId, Objects.requireNonNull(connection.getId()), path, nativeId));
        var project = new Project();
        project.setServerId(Objects.requireNonNull(provider.getId()));
        project.setNativeId(nativeId);
        project.setPathWithNamespace(path);
        project.setWebUrl(provider.getServerUrl() + "/" + path);
        return new MilestoneChange(
                jdbc,
                MilestoneChange.GITLAB,
                projects.saveAndFlush(project).getId(),
                (title, updatedAt, id) -> signed(presentKey, connection, "Milestone Hook", id, """
                        {"object_kind":"milestone","event_type":"milestone","action":"update",
                         "project":{"id":%d,"name":"app","path_with_namespace":"%s"},
                         "object_attributes":{"id":%d,"iid":1,"project_id":%d,"title":"%s","state":"active",
                          "created_at":"2026-01-01T00:00:00Z","updated_at":"%s"}}
                        """.formatted(
                                nativeId, path, nativeId, nativeId, title, updatedAt)));
    }

    private static String serverUrl(Connection connection) {
        return ((GitLabConfig) connection.getConfig()).serverUrl();
    }

    /** Each GitLab server counts from one, so two groups, projects, milestones and deliveries can have the same id. */
    @UnboundEntryPoint
    @Test
    void shouldApplyEachDeliveryToTheProjectOnItsOwnServerWhenTheIdsAreTheSame() {
        var first = connect(ConnectionState.ACTIVE);
        var second =
                asCaller(() -> connect(ConnectionState.ACTIVE, connection(workspace(first), OTHER_SERVER), hooks()));
        var atFirst = asCaller(() -> change(first));
        var atSecond = asCaller(() -> change(second));
        String id = UUID.randomUUID().toString();

        apply(first, atFirst.delivery(1, id));
        assertThat(atFirst.stored()).isEqualTo(atFirst.expected(1));
        assertThat(atSecond.stored()).isNull();

        apply(second, atSecond.delivery(2, id));
        assertThat(atFirst.stored()).isEqualTo(atFirst.expected(1));
        assertThat(atSecond.stored()).isEqualTo(atSecond.expected(2));

        var withTheTokenOfTheFirst = new Delivery(
                atSecond.delivery(3, id).path(),
                atFirst.delivery(3, id).headers(),
                atSecond.delivery(3, id).body());
        assertThat(post(withTheTokenOfTheFirst)).isEqualTo(HttpStatus.UNAUTHORIZED);

        asCaller(() -> disconnect(first));
        double refused = rejected("connection-not-active");
        assertThat(post(atFirst.delivery(3, UUID.randomUUID().toString()))).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(rejected("connection-not-active")).isEqualTo(refused + 1);
        apply(second, atSecond.delivery(3, UUID.randomUUID().toString()));
        assertThat(atFirst.stored()).isEqualTo(atFirst.expected(1));
        assertThat(atSecond.stored()).isEqualTo(atSecond.expected(3));
    }

    private Connection disconnect(Connection connection) {
        return Objects.requireNonNull(transactions.execute(status -> {
            long id = Objects.requireNonNull(connection.getId());
            connections.acquireLifecycleLock(id, connection.getWorkspaceId());
            var ended = connections
                    .findByIdAndWorkspaceId(id, connection.getWorkspaceId())
                    .orElseThrow();
            ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
            return connections.saveAndFlush(ended);
        }));
    }

    private Delivery signed(String key, Connection connection, String hook, String id, String body) {
        long connectionId = Objects.requireNonNull(connection.getId());
        var workspace = workspace(connection);
        var held = held(connection);
        var route = GitLabProofFixture.route(
                connectionId,
                Objects.requireNonNull(workspace.getId()),
                serverUrl(connection),
                GROUP,
                Objects.requireNonNull(held.registration()),
                held.single().orElseThrow().id());
        String keyId = routingMac(key, "hephaestus-gitlab-route-key").substring(0, 16);
        String routeId = routingMac(key, "hephaestus-gitlab-route-id\n" + route.canonical())
                .substring(0, 22);
        return new Delivery(
                "/webhooks/gitlab/connections/" + connectionId + "/" + keyId + "/" + routeId,
                Map.of(
                        signatureHeader(),
                        token(routes.issue(route).token(), keyId, key),
                        "X-Gitlab-Event",
                        hook,
                        "X-Gitlab-Event-UUID",
                        id,
                        "X-Gitlab-Webhook-UUID",
                        id),
                body);
    }

    /** The token of the server, signed with the key of the test. */
    private String token(String token, String keyId, String key) {
        try {
            var issued = SignedJWT.parse(token);
            var signed = new SignedJWT(
                    new JWSHeader.Builder(issued.getHeader()).keyID(keyId).build(), issued.getJWTClaimsSet());
            signed.sign(new MACSigner(key));
            return signed.serialize();
        } catch (ParseException | JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    String signatureHeader() {
        return "X-Gitlab-Token";
    }

    @Override
    String bodyNotSignedBecause() {
        return "GitLab sends the secret token of the webhook and signs no body";
    }
}
